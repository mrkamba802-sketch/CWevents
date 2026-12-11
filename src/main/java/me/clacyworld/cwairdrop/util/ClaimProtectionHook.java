package me.clacyworld.cwairdrop.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * Необязательные проверки земельных приватов, которые не обязаны быть
 * представлены регионами WorldGuard. Сейчас подключён GriefPrevention.
 *
 * ProtectionStones отдельно покрывается WorldGuardHook: ProtectionStones
 * создаёт именно регионы WorldGuard.
 */
public final class ClaimProtectionHook {

    private final JavaPlugin plugin;
    private boolean initialized;
    private Plugin griefPreventionPlugin;
    private Object griefPreventionInstance;
    private Object griefPreventionDataStore;
    private Method getClaimAtMethod;
    private boolean griefPreventionAvailable;
    private boolean warningLogged;

    public ClaimProtectionHook(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Проверяет, принадлежит ли колонка земельному привату.
     * GriefPrevention проверяется с ignoreHeight=true, поэтому приват
     * учитывается на любой высоте и глубине.
     */
    public boolean isClaimed(Location location) {
        if (location == null || location.getWorld() == null) {
            return true;
        }

        initialize();
        if (griefPreventionPlugin == null || !griefPreventionPlugin.isEnabled()) {
            return false;
        }
        if (!griefPreventionAvailable) {
            // Fail closed: при установленном GP и недоступном API не запускаем
            // разлом вслепую через потенциально защищённый участок.
            return true;
        }

        try {
            return getClaimAtMethod.invoke(
                    griefPreventionDataStore, location, true, null
            ) != null;
        } catch (ReflectiveOperationException | LinkageError exception) {
            logFailure(exception);
            griefPreventionAvailable = false;
            return true;
        }
    }

    /** Checks the configured GriefPrevention claim-modification tool. */
    public boolean isClaimModificationTool(Material material) {
        if (material == null) {
            return false;
        }
        initialize();
        if (griefPreventionPlugin == null || !griefPreventionPlugin.isEnabled()) {
            return false;
        }
        if (!griefPreventionAvailable || griefPreventionInstance == null) {
            return material == Material.GOLDEN_SHOVEL;
        }
        try {
            Field field = griefPreventionInstance.getClass()
                    .getField("config_claims_modificationTool");
            Object configured = field.get(griefPreventionInstance);
            return configured == material;
        } catch (ReflectiveOperationException | LinkageError exception) {
            logFailure(exception);
            return material == Material.GOLDEN_SHOVEL;
        }
    }

    private void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;

        griefPreventionPlugin = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (griefPreventionPlugin == null || !griefPreventionPlugin.isEnabled()) {
            griefPreventionPlugin = null;
            return;
        }

        try {
            ClassLoader loader = griefPreventionPlugin.getClass().getClassLoader();
            Class<?> griefPreventionClass = Class.forName(
                    "me.ryanhamshire.GriefPrevention.GriefPrevention", true, loader
            );
            Field instanceField = griefPreventionClass.getField("instance");
            Object instance = instanceField.get(null);
            if (instance == null) {
                instance = griefPreventionPlugin;
            }
            griefPreventionInstance = instance;

            Field dataStoreField = griefPreventionClass.getField("dataStore");
            griefPreventionDataStore = dataStoreField.get(instance);
            if (griefPreventionDataStore == null) {
                throw new NoSuchFieldException("GriefPrevention.dataStore is null");
            }

            for (Method method : griefPreventionDataStore.getClass().getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("getClaimAt")
                        && parameters.length == 3
                        && parameters[0] == Location.class
                        && parameters[1] == boolean.class) {
                    getClaimAtMethod = method;
                    break;
                }
            }

            if (getClaimAtMethod == null) {
                throw new NoSuchMethodException(
                        "DataStore.getClaimAt(Location, boolean, Claim)"
                );
            }
            griefPreventionAvailable = true;
        } catch (ReflectiveOperationException | LinkageError exception) {
            logFailure(exception);
            griefPreventionAvailable = false;
        }
    }

    private void logFailure(Throwable exception) {
        if (!warningLogged) {
            plugin.getLogger().log(Level.WARNING,
                    "Не удалось проверить приваты GriefPrevention. "
                            + "Разлом будет пропускать потенциально защищённые точки.",
                    exception);
            warningLogged = true;
        }
    }
}
