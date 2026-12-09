package me.clacyworld.cwairdrop.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Необязательная интеграция с WorldGuard без жёсткой зависимости от его API.
 * Если WorldGuard установлен, любая не-глобальная область считается приватной.
 * При ошибке reflection проверка закрывается безопасно: кандидат пропускается.
 */
public final class WorldGuardHook {

    private final Logger logger;
    private boolean warningLogged;

    public WorldGuardHook(Plugin owner) {
        this.logger = owner.getLogger();
    }

    public boolean isProtected(Location location) {
        Plugin worldGuard = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (worldGuard == null || !worldGuard.isEnabled()) {
            return false;
        }

        try {
            Class<?> worldGuardClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object instance = worldGuardClass.getMethod("getInstance").invoke(null);
            Object platform = instance.getClass().getMethod("getPlatform").invoke(instance);
            Object regionContainer = platform.getClass().getMethod("getRegionContainer").invoke(platform);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object adaptedLocation = adapterClass.getMethod("adapt", Location.class).invoke(null, location);

            Object query = regionContainer.getClass().getMethod("createQuery").invoke(regionContainer);
            Class<?> worldEditLocationClass = Class.forName("com.sk89q.worldedit.util.Location");
            Class<?> regionQueryClass =
                    Class.forName("com.sk89q.worldguard.protection.regions.RegionQuery");

            Object applicableSet = regionQueryClass
                    .getMethod("getApplicableRegions", worldEditLocationClass)
                    .invoke(query, adaptedLocation);

            Class<?> applicableSetClass =
                    Class.forName("com.sk89q.worldguard.protection.ApplicableRegionSet");
            Collection<?> regions = (Collection<?>) applicableSetClass
                    .getMethod("getRegions")
                    .invoke(applicableSet);

            for (Object region : regions) {
                Method getId = region.getClass().getMethod("getId");
                String id = String.valueOf(getId.invoke(region));
                if (!"__global__".equalsIgnoreCase(id)) {
                    return true;
                }
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError exception) {
            if (!warningLogged) {
                logger.log(Level.WARNING,
                        "Не удалось проверить WorldGuard region; потенциальная точка будет пропущена.",
                        exception);
                warningLogged = true;
            }
            return true;
        }
    }
}
