package me.clacyworld.cwairdrop.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.logging.Level;

/**
 * Необязательные проверки земельных приватов, которые не обязаны быть
 * представлены регионами WorldGuard.
 *
 * Поддерживаются GriefPrevention и WeelsBlockPrivates. Для последнего
 * используется reflection, поэтому CW-AirDrop не требует его API при сборке.
 */
public final class ClaimProtectionHook {

    private final JavaPlugin plugin;
    private boolean initialized;

    private Plugin griefPreventionPlugin;
    private Object griefPreventionInstance;
    private Object griefPreventionDataStore;
    private Method getClaimAtMethod;
    private boolean griefPreventionAvailable;
    private boolean griefPreventionWarningLogged;

    private Plugin weelsBlockPrivatesPlugin;
    private Object weelsRegionManager;
    private Method getWeelsRegionsMethod;
    private Method weelsIsInsideMethod;
    private NamespacedKey weelsPrivateBlockKey;
    private boolean weelsBlockPrivatesAvailable;
    private boolean weelsWarningLogged;

    public ClaimProtectionHook(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Проверяет земельную защиту на любой высоте.
     * GriefPrevention вызывается с ignoreHeight=true, а WeelsBlockPrivates
     * использует собственную трёхмерную область каждого привата.
     */
    public boolean isClaimed(Location location) {
        if (location == null || location.getWorld() == null) {
            return true;
        }

        initialize();
        if (isInsideWeelsBlockPrivate(location)) {
            return true;
        }

        if (griefPreventionPlugin == null || !griefPreventionPlugin.isEnabled()) {
            return false;
        }
        if (!griefPreventionAvailable) {
            // Fail closed: не запускаем разлом вслепую через потенциально защищённый участок.
            return true;
        }

        try {
            return getClaimAtMethod.invoke(
                    griefPreventionDataStore, location, true, null
            ) != null;
        } catch (ReflectiveOperationException | LinkageError exception) {
            logGriefPreventionFailure(exception);
            griefPreventionAvailable = false;
            return true;
        }
    }

    /**
     * Проверяет конкретную координату внутри трёхмерного привата
     * WeelsBlockPrivates. Вызывается для каждого уровня высоты полосы разлома.
     */
    public boolean isInsideWeelsBlockPrivate(Location location) {
        if (location == null || location.getWorld() == null) {
            return true;
        }

        initialize();
        if (weelsBlockPrivatesPlugin == null || !weelsBlockPrivatesPlugin.isEnabled()) {
            return false;
        }
        if (!weelsBlockPrivatesAvailable) {
            // Fail closed: при ошибке API считаем точку защищённой.
            return true;
        }

        try {
            Object result = getWeelsRegionsMethod.invoke(weelsRegionManager);
            if (!(result instanceof Collection<?> regions)) {
                throw new IllegalStateException(
                        "WeelsBlockPrivates RegionManager.getAllRegions() did not return a Collection"
                );
            }

            for (Object region : regions) {
                if (region != null
                        && Boolean.TRUE.equals(weelsIsInsideMethod.invoke(region, location))) {
                    return true;
                }
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            logWeelsFailure(exception);
            weelsBlockPrivatesAvailable = false;
            return true;
        }
    }

    /**
     * Определяет именно предмет-приват WeelsBlockPrivates, а не любой блок
     * такого же материала. Плагин записывает в PDC строковый ключ wbp_block_type.
     */
    public boolean isWeelsPrivateBlock(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return false;
        }

        initialize();
        if (weelsBlockPrivatesPlugin == null || !weelsBlockPrivatesPlugin.isEnabled()
                || weelsPrivateBlockKey == null) {
            return false;
        }

        try {
            return item.getItemMeta().getPersistentDataContainer()
                    .has(weelsPrivateBlockKey, PersistentDataType.STRING);
        } catch (RuntimeException | LinkageError exception) {
            logWeelsFailure(exception);
            return false;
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
            logGriefPreventionFailure(exception);
            return material == Material.GOLDEN_SHOVEL;
        }
    }

    private void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;

        initializeWeelsBlockPrivates();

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
            logGriefPreventionFailure(exception);
            griefPreventionAvailable = false;
        }
    }

    private void initializeWeelsBlockPrivates() {
        weelsBlockPrivatesPlugin = Bukkit.getPluginManager().getPlugin("WeelsBlockPrivates");
        if (weelsBlockPrivatesPlugin == null || !weelsBlockPrivatesPlugin.isEnabled()) {
            weelsBlockPrivatesPlugin = null;
            return;
        }

        try {
            weelsPrivateBlockKey = new NamespacedKey(
                    weelsBlockPrivatesPlugin, "wbp_block_type"
            );

            Object manager = weelsBlockPrivatesPlugin.getClass()
                    .getMethod("getRegionManager").invoke(weelsBlockPrivatesPlugin);
            if (manager == null) {
                throw new IllegalStateException("WeelsBlockPrivates RegionManager is null");
            }

            Method getRegions = manager.getClass().getMethod("getAllRegions");
            Class<?> regionClass = Class.forName(
                    "me.weels.blockprivates.models.PrivateRegion",
                    false,
                    weelsBlockPrivatesPlugin.getClass().getClassLoader()
            );
            Method isInside = regionClass.getMethod("isInside", Location.class);

            weelsRegionManager = manager;
            getWeelsRegionsMethod = getRegions;
            weelsIsInsideMethod = isInside;
            weelsBlockPrivatesAvailable = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            logWeelsFailure(exception);
            weelsBlockPrivatesAvailable = false;
        }
    }

    private void logGriefPreventionFailure(Throwable exception) {
        if (!griefPreventionWarningLogged) {
            plugin.getLogger().log(Level.WARNING,
                    "Не удалось проверить приваты GriefPrevention. "
                            + "Разлом будет считать потенциально защищённые точки занятыми.",
                    exception);
            griefPreventionWarningLogged = true;
        }
    }

    private void logWeelsFailure(Throwable exception) {
        if (!weelsWarningLogged) {
            plugin.getLogger().log(Level.WARNING,
                    "Не удалось проверить приваты WeelsBlockPrivates. "
                            + "Разлом будет считать потенциально защищённые точки занятыми.",
                    exception);
            weelsWarningLogged = true;
        }
    }
}
