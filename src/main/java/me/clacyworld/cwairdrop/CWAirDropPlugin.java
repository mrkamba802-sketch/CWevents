package me.clacyworld.cwairdrop;

import me.clacyworld.cwairdrop.command.AirDropCommand;
import me.clacyworld.cwairdrop.event.AirDropListener;
import me.clacyworld.cwairdrop.event.RazlomListener;
import me.clacyworld.cwairdrop.event.RazlomOreListener;
import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.menu.LootMenu;
import me.clacyworld.cwairdrop.menu.LootMenuListener;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

public final class CWAirDropPlugin extends JavaPlugin {

    private AirDropManager airDropManager;
    private RazlomManager razlomManager;
    private File razlomFile;
    private FileConfiguration razlomConfig;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();

        loadRazlomConfig();

        WorldGuardHook worldGuardHook = new WorldGuardHook(this);
        LootTable airDropLoot = new LootTable(this, getConfig(), "loot", this::saveConfig);
        LootTable razlomLoot = new LootTable(this, razlomConfig, "loot", this::saveRazlomConfig);

        this.airDropManager = new AirDropManager(this, worldGuardHook, airDropLoot);
        this.razlomManager = new RazlomManager(this, worldGuardHook, razlomConfig, razlomLoot);

        LootMenu airDropMenu = new LootMenu(airDropLoot, "airdrop");
        LootMenu razlomMenu = new LootMenu(razlomLoot, "razlom");

        getServer().getPluginManager().registerEvents(
                new AirDropListener(this, airDropManager), this);
        getServer().getPluginManager().registerEvents(
                new RazlomListener(this, razlomManager), this);
        getServer().getPluginManager().registerEvents(
                new RazlomOreListener(this, razlomManager), this);
        getServer().getPluginManager().registerEvents(
                new LootMenuListener(this, airDropMenu, airDropLoot), this);
        getServer().getPluginManager().registerEvents(
                new LootMenuListener(this, razlomMenu, razlomLoot), this);

        PluginCommand command = Objects.requireNonNull(
                getCommand("cwairdrop"),
                "cwairdrop command is missing from plugin.yml"
        );
        AirDropCommand executor = new AirDropCommand(
                this,
                airDropManager,
                razlomManager,
                Map.of("airdrop", airDropMenu, "razlom", razlomMenu),
                Map.of("airdrop", airDropLoot, "razlom", razlomLoot)
        );
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        getLogger().info("CW-AirDrop enabled: airdrop + tectonic rift.");
    }

    private void loadRazlomConfig() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Не удалось создать папку плагина.");
        }
        razlomFile = new File(getDataFolder(), "razlom.yml");
        if (!razlomFile.exists()) {
            saveResource("razlom.yml", false);
        }
        razlomConfig = YamlConfiguration.loadConfiguration(razlomFile);

        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getResource("razlom.yml")),
                StandardCharsets.UTF_8
        )) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            razlomConfig.setDefaults(defaults);
            razlomConfig.options().copyDefaults(true);
            saveRazlomConfig();
        } catch (IOException | NullPointerException exception) {
            getLogger().severe("Не удалось загрузить значения по умолчанию razlom.yml: "
                    + exception.getMessage());
        }
    }

    public void saveRazlomConfig() {
        if (razlomConfig == null || razlomFile == null) {
            return;
        }
        try {
            razlomConfig.save(razlomFile);
        } catch (IOException exception) {
            getLogger().severe("Не удалось сохранить razlom.yml: " + exception.getMessage());
        }
    }

    @Override
    public void onDisable() {
        if (razlomManager != null) {
            razlomManager.shutdown();
        }
        if (airDropManager != null) {
            airDropManager.shutdown();
        }
        getLogger().info("CW-AirDrop disabled.");
    }

    /**
     * Сохраняет существующие пользовательские настройки и постепенно дополняет их
     * новыми параметрами при обновлении плагина.
     */
    private void migrateConfig() {
        int configVersion = getConfig().getInt("config-version", 1);
        if (configVersion < 2) {
            if (getConfig().getInt("auto.interval-minutes", 120) == 120) {
                getConfig().set("auto.interval-minutes", 60);
            }
            if (getConfig().getLong("auto.start-delay-seconds", 60L) == 60L) {
                getConfig().set("auto.start-delay-seconds", 3600L);
            }
        }
        if (configVersion < 3) {
            getConfig().set("config-version", 3);
            getConfig().options().copyDefaults(true);
            saveConfig();
            getLogger().info("Конфигурация CW-AirDrop обновлена до версии 3.");
        }
    }

    public AirDropManager getAirDropManager() {
        return airDropManager;
    }

    public RazlomManager getRazlomManager() {
        return razlomManager;
    }
}
