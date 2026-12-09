package me.clacyworld.cwairdrop;

import me.clacyworld.cwairdrop.command.AirDropCommand;
import me.clacyworld.cwairdrop.event.AirDropListener;
import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.menu.LootMenu;
import me.clacyworld.cwairdrop.menu.LootMenuListener;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

public final class CWAirDropPlugin extends JavaPlugin {

    private AirDropManager airDropManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateConfig();

        WorldGuardHook worldGuardHook = new WorldGuardHook(this);
        this.airDropManager = new AirDropManager(this, worldGuardHook);

        LootTable lootTable = airDropManager.getLootTable();
        LootMenu lootMenu = new LootMenu(this, lootTable);

        getServer().getPluginManager().registerEvents(
                new AirDropListener(this, airDropManager),
                this
        );
        getServer().getPluginManager().registerEvents(
                new LootMenuListener(this, lootMenu, lootTable),
                this
        );

        PluginCommand command = Objects.requireNonNull(
                getCommand("cwairdrop"),
                "cwairdrop command is missing from plugin.yml"
        );
        AirDropCommand executor = new AirDropCommand(this, airDropManager, lootMenu);
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        getLogger().info("CW-AirDrop enabled.");
    }

    @Override
    public void onDisable() {
        if (airDropManager != null) {
            airDropManager.shutdown();
        }
        getLogger().info("CW-AirDrop disabled.");
    }


    /**
     * Переводит существующую конфигурацию с версии 1 на часовое расписание
     * и новые сообщения защиты. Остальные пользовательские настройки сохраняются.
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

            getConfig().options().copyDefaults(true);
            getConfig().set("config-version", 2);
            saveConfig();
            getLogger().info("Конфигурация CW-AirDrop обновлена до версии 2.");
        }
    }

    public AirDropManager getAirDropManager() {
        return airDropManager;
    }
}
