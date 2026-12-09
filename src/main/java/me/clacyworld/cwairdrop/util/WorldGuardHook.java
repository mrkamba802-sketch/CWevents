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
 * Reflection API и RegionQuery кэшируются, чтобы поиск точки не выполнял
 * повторный поиск классов и методов для каждой координаты.
 */
public final class WorldGuardHook {

    private final Logger logger;
    private boolean initialized;
    private boolean available;
    private boolean warningLogged;

    private Plugin worldGuardPlugin;
    private Object regionQuery;
    private Method adaptLocationMethod;
    private Method getApplicableRegionsMethod;
    private Method getRegionsMethod;
    private Method getRegionIdMethod;

    public WorldGuardHook(Plugin owner) {
        this.logger = owner.getLogger();
    }

    public boolean isProtected(Location location) {
        if (location == null || location.getWorld() == null) {
            return true;
        }

        initialize();
        if (worldGuardPlugin == null) {
            return false;
        }
        // Если WG был выключен после инициализации, не разрешаем спавн вслепую.
        if (!worldGuardPlugin.isEnabled()) {
            return true;
        }
        if (!available) {
            return true;
        }

        try {
            Object adaptedLocation = adaptLocationMethod.invoke(null, location);
            Object applicableSet = getApplicableRegionsMethod.invoke(regionQuery, adaptedLocation);
            Collection<?> regions = (Collection<?>) getRegionsMethod.invoke(applicableSet);

            for (Object region : regions) {
                String id = String.valueOf(getRegionIdMethod.invoke(region));
                if (!"__global__".equalsIgnoreCase(id)) {
                    return true;
                }
            }
            return false;
        } catch (ReflectiveOperationException exception) {
            logFailure(exception);
            available = false;
            return true;
        } catch (LinkageError error) {
            logFailure(error);
            available = false;
            return true;
        }
    }

    private void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;

        worldGuardPlugin = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (worldGuardPlugin == null || !worldGuardPlugin.isEnabled()) {
            worldGuardPlugin = null;
            return;
        }

        try {
            Class<?> worldGuardClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object instance = worldGuardClass.getMethod("getInstance").invoke(null);
            Object platform = instance.getClass().getMethod("getPlatform").invoke(instance);
            Object regionContainer = platform.getClass()
                    .getMethod("getRegionContainer").invoke(platform);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            adaptLocationMethod = adapterClass.getMethod("adapt", Location.class);
            Object query = regionContainer.getClass().getMethod("createQuery").invoke(regionContainer);

            Class<?> worldEditLocationClass = Class.forName("com.sk89q.worldedit.util.Location");
            Class<?> regionQueryClass =
                    Class.forName("com.sk89q.worldguard.protection.regions.RegionQuery");
            getApplicableRegionsMethod = regionQueryClass
                    .getMethod("getApplicableRegions", worldEditLocationClass);

            Class<?> applicableSetClass =
                    Class.forName("com.sk89q.worldguard.protection.ApplicableRegionSet");
            getRegionsMethod = applicableSetClass.getMethod("getRegions");

            Class<?> protectedRegionClass =
                    Class.forName("com.sk89q.worldguard.protection.regions.ProtectedRegion");
            getRegionIdMethod = protectedRegionClass.getMethod("getId");

            regionQuery = query;
            available = true;
        } catch (ReflectiveOperationException exception) {
            logFailure(exception);
            available = false;
        } catch (LinkageError error) {
            logFailure(error);
            available = false;
        }
    }

    private void logFailure(Exception exception) {
        if (!warningLogged) {
            logger.log(Level.WARNING,
                    "Не удалось проверить WorldGuard region; потенциальная точка будет пропущена.",
                    exception);
            warningLogged = true;
        }
    }

    private void logFailure(LinkageError error) {
        if (!warningLogged) {
            logger.log(Level.WARNING,
                    "Не удалось проверить WorldGuard region; потенциальная точка будет пропущена.",
                    error);
            warningLogged = true;
        }
    }
}
