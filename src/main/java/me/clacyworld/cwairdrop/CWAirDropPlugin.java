package me.clacyworld.cwairdrop;

import me.clacyworld.cwairdrop.command.AirDropCommand;
import me.clacyworld.cwairdrop.event.AirDropListener;
import me.clacyworld.cwairdrop.event.RazlomListener;
import me.clacyworld.cwairdrop.event.RazlomOreListener;
import me.clacyworld.cwairdrop.event.EventClaimCreationListener;
import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.menu.LootMenu;
import me.clacyworld.cwairdrop.menu.LootMenuListener;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
import me.clacyworld.cwairdrop.util.ClaimProtectionHook;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

public final class CWAirDropPlugin extends JavaPlugin {

    private static final List<String> AIRDROP_IDS = List.of("airdrop1", "airdrop2", "airdrop3");
    private static final ZoneId MOSCOW_ZONE = ZoneId.of("Europe/Moscow");
    private static final LocalTime AIRDROP_REST_START = LocalTime.of(22, 0);
    private static final LocalTime AIRDROP_REST_END = LocalTime.of(6, 0);

    private final Map<String, File> airdropFiles = new LinkedHashMap<>();
    private final Map<String, FileConfiguration> airdropConfigs = new LinkedHashMap<>();
    private final Map<String, LootTable> lootTables = new LinkedHashMap<>();
    private final Map<String, AirDropManager> airDropManagers = new LinkedHashMap<>();
    private final Map<String, LootMenu> lootMenus = new LinkedHashMap<>();

    private RazlomManager razlomManager;
    private File razlomFile;
    private FileConfiguration razlomConfig;
    private BukkitTask automaticAirdropTask;

    @Override
    public void onEnable() {
        ensureDataFolder();

        for (String id : AIRDROP_IDS) {
            FileConfiguration config = loadAirdropConfig(id);
            airdropConfigs.put(id, config);
        }
        loadRazlomConfig();

        WorldGuardHook worldGuardHook = new WorldGuardHook(this);
        ClaimProtectionHook claimProtectionHook = new ClaimProtectionHook(this);

        for (String id : AIRDROP_IDS) {
            FileConfiguration config = airdropConfigs.get(id);
            LootTable lootTable = new LootTable(this, config, "loot",
                    () -> saveAirdropConfig(id));
            lootTables.put(id, lootTable);

            AirDropManager manager = new AirDropManager(
                    this, worldGuardHook, lootTable, config, id
            );
            airDropManagers.put(id, manager);
        }

        LootTable razlomLoot = new LootTable(this, razlomConfig, "loot", this::saveRazlomConfig);
        lootTables.put("razlom", razlomLoot);
        this.razlomManager = new RazlomManager(
                this, worldGuardHook, razlomConfig, razlomLoot, claimProtectionHook);

        for (String id : AIRDROP_IDS) {
            AirDropManager manager = airDropManagers.get(id);
            getServer().getPluginManager().registerEvents(
                    new AirDropListener(this, manager), this);

            LootMenu menu = new LootMenu(lootTables.get(id), id);
            getServer().getPluginManager().registerEvents(
                    new LootMenuListener(this, menu, lootTables.get(id)), this);
            lootMenus.put(id, menu);
        }

        LootMenu razlomMenu = new LootMenu(razlomLoot, "razlom");
        lootMenus.put("razlom", razlomMenu);
        getServer().getPluginManager().registerEvents(
                new LootMenuListener(this, razlomMenu, razlomLoot), this);
        getServer().getPluginManager().registerEvents(
                new RazlomListener(this, razlomManager), this);
        getServer().getPluginManager().registerEvents(
                new RazlomOreListener(this, razlomManager), this);

        // Уже существующие приваты не обходятся. Этот обработчик запрещает
        // только создание новых приватных регионов/claims в активных зонах.
        getServer().getPluginManager().registerEvents(
                new EventClaimCreationListener(
                        this, airDropManagers.values(), razlomManager, claimProtectionHook), this);

        PluginCommand command = Objects.requireNonNull(
                getCommand("cwairdrop"),
                "cwairdrop command is missing from plugin.yml"
        );
        AirDropCommand executor = new AirDropCommand(
                this, airDropManagers, razlomManager, lootMenus, lootTables
        );
        command.setExecutor(executor);
        command.setTabCompleter(executor);

        scheduleAutomaticAirdrops();
        getLogger().info("CW-AirDrop enabled: airdrop1 + airdrop2 + airdrop3 + tectonic rift.");
    }

    private void ensureDataFolder() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Не удалось создать папку CW-AirDrop.");
        }
    }

    private FileConfiguration loadAirdropConfig(String id) {
        File file = new File(getDataFolder(), id + ".yml");
        if (!file.exists()) {
            if (id.equals("airdrop1")) {
                migrateLegacyConfig(file);
            }
            if (!file.exists()) {
                saveResource(id + ".yml", false);
            }
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(file);
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getResource(id + ".yml")),
                StandardCharsets.UTF_8
        )) {
            YamlConfiguration defaults = YamlConfiguration.loadConfiguration(reader);
            int previousConfigVersion = config.getInt("config-version", 0);
            config.setDefaults(defaults);
            config.options().copyDefaults(true);

            // Новые шансы уровней и веса выбора добавлены в версии 6.
            if (previousConfigVersion < 6) {
                double oldChance = switch (id) {
                    case "airdrop2" -> 55.0;
                    case "airdrop3" -> 46.0;
                    default -> 70.0;
                };
                double newChance = defaultChance(id);
                if (Math.abs(config.getDouble("auto.chance", oldChance) - oldChance) < 0.0001) {
                    config.set("auto.chance", newChance);
                }
                if (!config.contains("auto.selection-weight")) {
                    config.set("auto.selection-weight", defaultSelectionWeight(id));
                }
                config.set("config-version", 6);
            }
            if (previousConfigVersion < 7) {
                config.set("config-version", 7);
            }
            if (previousConfigVersion < 8) {
                double previousDefaultChance = switch (id) {
                    case "airdrop2" -> 85.0;
                    case "airdrop3" -> 55.0;
                    default -> 100.0;
                };
                if (Math.abs(config.getDouble("auto.chance", previousDefaultChance)
                        - previousDefaultChance) < 0.0001) {
                    config.set("auto.chance", defaultChance(id));
                }
                if (Math.abs(config.getDouble("protection.radius", 30.0) - 30.0) < 0.0001) {
                    config.set("protection.radius", 50.0);
                }
                config.set("config-version", 8);
            }

            // Старый config.yml содержал прежний диапазон 17–29 предметов.
            // При миграции обычный аирдроп получает новый диапазон 7–13.
            if (id.equals("airdrop1") && config.getInt("config-version", 1) < 5) {
                if (config.getLong("auto.interval-minutes", 60L) == 120L) {
                    config.set("auto.interval-minutes", 60L);
                }
                if (config.getLong("auto.start-delay-seconds", 3600L) == 60L) {
                    config.set("auto.start-delay-seconds", 3600L);
                }
                config.set("config-version", 5);

                if (config.getInt("loot.min-items-per-airdrop", 17) == 17
                        && config.getInt("loot.max-items-per-airdrop", 29) == 29) {
                    config.set("loot.min-items-per-airdrop", 7);
                    config.set("loot.max-items-per-airdrop", 13);
                }

                String defaultName = "&aОбычный Аирдроп";
                if ("&cАирдроп &8| &f%status% &8| &eX: %x% Y: %y% Z: %z% &8| &f%time%"
                        .equals(config.getString("bossbar.title"))) {
                    config.set("bossbar.title", defaultName
                            + " &8| &f%status% &8| &eX: %x% Y: %y% Z: %z% &8| &f%time%");
                }
                if ("&c&lТАИНСТВЕННЫЙ ГРУЗ".equals(config.getString("hologram.title"))) {
                    config.set("hologram.title", defaultName);
                }
                if ("&8Настройка лута аирдропа".equals(config.getString("loot.gui.title"))) {
                    config.set("loot.gui.title", "&8Лут: " + defaultName);
                }
                if ("&fНад миром замечен таинственный груз! Координаты: &e%x%, %y%, %z%&f."
                        .equals(config.getString("messages.start"))) {
                    config.set("messages.start",
                            "&fНачался &r%event-name%&f! Координаты: &e%x%, %y%, %z%&f.");
                }
                if ("&fАктивный груз: &e%x%, %y%, %z%&f. Стадия: &e%status%&f."
                        .equals(config.getString("messages.status-active"))) {
                    config.set("messages.status-active",
                            "&fАктивно событие &r%event-name%&f: &e%x%, %y%, %z%&f. Стадия: &e%status%&f.");
                }
                if ("&eИспользование: /cwairdrop create loot <шанс 0-100>"
                        .equals(config.getString("messages.loot-create-usage"))) {
                    config.set("messages.loot-create-usage",
                            "&eИспользование: /cwairdrop create <шанс 0-100> <название>");
                }
                if ("&aПредмет &f%item% &aдобавлен в лут с шансом &f%chance%&f%&a."
                        .equals(config.getString("messages.loot-added"))) {
                    config.set("messages.loot-added",
                            "&aПредмет &f%item% &aдобавлен в &f%event% &aс шансом &f%chance%&a%.");
                }
                if ("&fГруз приземлился! Захватите территорию и дождитесь открытия."
                        .equals(config.getString("messages.landed"))) {
                    config.set("messages.landed",
                            "&f%event-name% &fприземлился! Захватите территорию и дождитесь открытия.");
                }
                if ("&aГруз вскрыт! Начался фонтан лута."
                        .equals(config.getString("messages.opened"))) {
                    config.set("messages.opened",
                            "&a%event-name% &aвскрыт! Начался фонтан лута.");
                }
                if ("&aАирдроп завершён. Забирайте добычу!"
                        .equals(config.getString("messages.opened-finished"))) {
                    config.set("messages.opened-finished",
                            "&a%event-name% &aзавершён. Забирайте добычу!");
                }
                List<String> oldHelp = config.getStringList("messages.help");
                if (oldHelp.stream().anyMatch(line -> line.contains("create loot"))) {
                    config.set("messages.help", List.of(
                            "&8&m--------------------------------",
                            "&c&lCW-AirDrop &7— мировые события",
                            "&aОбычный Аирдроп &7— стандартные награды",
                            "&6Редкий Аирдроп &7— улучшенный лут",
                            "&cЛегендарный Аирдроп &7— ценные награды",
                            "&e/cwairdrop start <airdrop1|airdrop2|airdrop3|razlom> &7— запуск",
                            "&e/cwairdrop tp <название> &7— телепортация к событию",
                            "&e/cwairdrop create <шанс> <название> &7— добавить предмет из руки",
                            "&e/cwairdrop loot menu <название> &7— редактор лута",
                            "&e/cwairdrop status &7— статус событий",
                            "&8&m--------------------------------"
                    ));
                }
            }

            if (previousConfigVersion < 9) {
                // Единый случайный диапазон наград: от 6 до 15 стеков.
                // Пользовательские диапазоны, отличающиеся от прежних стандартов, сохраняются.
                int previousMinimum = switch (id) {
                    case "airdrop2" -> 8;
                    case "airdrop3" -> 6;
                    default -> 7;
                };
                int previousMaximum = switch (id) {
                    case "airdrop2" -> 12;
                    case "airdrop3" -> 11;
                    default -> 13;
                };
                if (config.getInt("loot.min-items-per-airdrop", previousMinimum) == previousMinimum
                        && config.getInt("loot.max-items-per-airdrop", previousMaximum) == previousMaximum) {
                    config.set("loot.min-items-per-airdrop", 6);
                    config.set("loot.max-items-per-airdrop", 15);
                }

                if (id.equals("airdrop3")) {
                    String oldLegendaryName = "&cЛегендарный Аирдроп";
                    String newLegendaryName = "&dЛегендарный Аирдроп";
                    if (oldLegendaryName.equals(config.getString("event.display-name"))) {
                        config.set("event.display-name", newLegendaryName);
                    }
                    if (oldLegendaryName.equals(config.getString("hologram.title"))) {
                        config.set("hologram.title", newLegendaryName);
                    }
                    String oldBossBarTitle = oldLegendaryName
                            + " &8| &f%status% &8| &eX: %x% Y: %y% Z: %z% &8| &f%time%";
                    if (oldBossBarTitle.equals(config.getString("bossbar.title"))) {
                        config.set("bossbar.title", oldBossBarTitle.replace(oldLegendaryName, newLegendaryName));
                    }
                    String oldLootTitle = "&8Лут: " + oldLegendaryName;
                    if (oldLootTitle.equals(config.getString("loot.gui.title"))) {
                        config.set("loot.gui.title", "&8Лут: " + newLegendaryName);
                    }
                    List<String> help = config.getStringList("messages.help");
                    if (help.contains(oldLegendaryName + " &7— ценные награды")) {
                        config.set("messages.help", help.stream()
                                .map(line -> line.equals(oldLegendaryName + " &7— ценные награды")
                                        ? newLegendaryName + " &7— ценные награды" : line)
                                .toList());
                    }
                }
                config.set("config-version", 9);
            }

            if (previousConfigVersion < 10) {
                // Обновляем только прежние стандартные значения, сохраняя ручные настройки.
                if (Math.abs(config.getDouble("protection.radius", 50.0) - 50.0) < 0.0001) {
                    config.set("protection.radius", 100.0);
                }
                if (config.getInt("event.loot-fountain-seconds", 5) == 5) {
                    config.set("event.loot-fountain-seconds", 10);
                }
                config.set("config-version", 10);
            }

            if (previousConfigVersion < 11) {
                // Снижаем прежнее значение по умолчанию, не затрагивая вручную заданные шансы.
                if (Math.abs(config.getDouble("protection.weakness-chance", 21.0) - 21.0) < 0.0001) {
                    config.set("protection.weakness-chance", 19.0);
                }
                config.set("config-version", 11);
            }

            if (previousConfigVersion < 12) {
                // Новые стандартные предметы копируются из resource defaults;
                // пользовательские записи и их шансы при этом не перезаписываются.
                config.set("config-version", 12);
            }

            if (previousConfigVersion < 13) {
                // Пользователь попросил начать таблицы всех трёх аирдропов с нуля.
                // Очищаем и встроенные, и ранее добавленные записи, не затрагивая
                // остальные параметры события и loot GUI.
                config.set("loot.items", null);
                config.createSection("loot.items");
                config.set("config-version", 13);
            }

            if (previousConfigVersion < 14) {
                // Новые стандартные значения аирдропа. Меняем только прежние
                // дефолты версии 13, чтобы сохранить индивидуальные настройки.
                if (config.getInt("loot.min-items-per-airdrop", 6) == 6) {
                    config.set("loot.min-items-per-airdrop", 7);
                }
                if (config.getInt("loot.max-items-per-airdrop", 15) == 15) {
                    config.set("loot.max-items-per-airdrop", 16);
                }
                if (config.getInt("event.loot-fountain-seconds", 10) == 10) {
                    config.set("event.loot-fountain-seconds", 8);
                }
                if (Math.abs(config.getDouble("protection.weakness-chance", 19.0) - 19.0)
                        < 0.0001) {
                    config.set("protection.weakness-chance", 5.0);
                }
                config.set("config-version", 14);
            }

            if (previousConfigVersion < 15) {
                // Добавлен отдельный настраиваемый текст запрета создания приватов.
                // Новое значение берётся из resource defaults; пользовательские поля сохранены.
                config.set("config-version", 15);
            }

            config.save(file);
        } catch (IOException | NullPointerException exception) {
            getLogger().severe("Не удалось загрузить " + id + ".yml: " + exception.getMessage());
        }

        airdropFiles.put(id, file);
        return config;
    }

    /**
     * Переносит старый config.yml в airdrop1.yml, не теряя пользовательские настройки.
     * Резервная копия остаётся рядом под именем config.yml.backup.
     */
    private void migrateLegacyConfig(File newFile) {
        File legacy = new File(getDataFolder(), "config.yml");
        if (!legacy.exists()) {
            return;
        }
        try {
            Files.copy(legacy.toPath(), newFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            File backup = new File(getDataFolder(), "config.yml.backup");
            Files.move(legacy.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            getLogger().info("Старый config.yml перенесён в airdrop1.yml; резервная копия: config.yml.backup.");
        } catch (IOException exception) {
            getLogger().severe("Не удалось перенести config.yml в airdrop1.yml: "
                    + exception.getMessage());
        }
    }

    private void saveAirdropConfig(String id) {
        FileConfiguration config = airdropConfigs.get(id);
        File file = airdropFiles.get(id);
        if (config == null || file == null) {
            return;
        }
        try {
            config.save(file);
        } catch (IOException exception) {
            getLogger().severe("Не удалось сохранить " + id + ".yml: " + exception.getMessage());
        }
    }

    private void loadRazlomConfig() {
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
            // Проверяем версию до copyDefaults(true), иначе версия из новых defaults
            // скроет отсутствие ключа в старом пользовательском файле.
            int previousConfigVersion = razlomConfig.getInt("config-version", 1);
            boolean legacyConfig = !razlomConfig.getKeys(false).contains("config-version")
                    || previousConfigVersion < 2;
            razlomConfig.setDefaults(defaults);
            razlomConfig.options().copyDefaults(true);

            // Однократное обновление старого razlom.yml до новых параметров.
            // Пользовательские значения отличаются от старых стандартов и сохраняются.
            if (legacyConfig) {
                if (razlomConfig.getLong("lifetime-seconds", 3600L) == 3600L) {
                    razlomConfig.set("lifetime-seconds", 3000L);
                }
                if (razlomConfig.getInt("precursor.warning-seconds", 120) == 120) {
                    razlomConfig.set("precursor.warning-seconds", 180);
                }
                if (Math.abs(razlomConfig.getDouble("rift.ore-wall-chance", 25.0) - 25.0) < 0.0001) {
                    razlomConfig.set("rift.ore-wall-chance", 18.0);
                }
                razlomConfig.set("config-version", 2);
            }
            if (previousConfigVersion < 3) {
                // Старый лимит 400 блоков за тик мог вызывать кратковременные просадки TPS.
                if (razlomConfig.getInt("rift.blocks-per-tick", 400) == 400) {
                    razlomConfig.set("rift.blocks-per-tick", 100);
                }
                razlomConfig.set("collapse.blocks-per-tick",
                        Math.max(1, razlomConfig.getInt("collapse.blocks-per-tick", 100)));
                razlomConfig.set("config-version", 3);
            }
            if (previousConfigVersion < 4) {
                razlomConfig.set("config-version", 4);
            }
            if (previousConfigVersion < 5) {
                // Обновляем только старые значения по умолчанию: индивидуальные
                // тексты и префикс, настроенные владельцем сервера, сохраняются.
                migrateRazlomDefault(razlomConfig, "messages.prefix",
                        "&8[&4Разлом&8] ",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» ");
                migrateRazlomDefault(razlomConfig, "bossbar.title",
                        "&c&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8| &fX: %x% Z: %z% &8| &e%time%",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» &fX: %x% Z: %z% &8| &b%time%");
                migrateRazlomDefault(razlomConfig, "bossbar.warning-title",
                        "&c&lРАЗЛОМ СХЛОПЫВАЕТСЯ &8| &fX: %x% Z: %z% &8| &e%time%",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» &fСХЛОПЫВАЕТСЯ &8| &b%time%");
                migrateRazlomDefault(razlomConfig, "collapse.warning-message",
                        "&cРазлом начинает схлопываться! Выбирайтесь на поверхность!",
                        "&fРазлом начинает схлопываться! Выбирайтесь на поверхность!");

                String[][] restrictionMessages = {
                        {"commands", "&fВ радиусе &a(%radius% блоков) &fкоманды запрещены.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fкоманды запрещены."},
                        {"blocks", "&fВ радиусе &a(%radius% блоков) &fустановка блоков запрещена.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fустановка блоков запрещена."},
                        {"liquids", "&fВ радиусе &a(%radius% блоков) &fразлив воды и лавы запрещён.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fразлив воды и лавы запрещён."},
                        {"tridents", "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fтрезубцы запрещены."},
                        {"elytra", "&fВ радиусе &a(%radius% блоков) &fэлитры запрещены.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fэлитры запрещены."},
                        {"fireworks", "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.",
                                "%prefix%&fВ радиусе &b(%radius% блоков) &fфейерверки запрещены."}
                };
                for (String[] entry : restrictionMessages) {
                    migrateRazlomDefault(razlomConfig, "quarantine.messages." + entry[0],
                            entry[1], entry[2]);
                }

                migrateRazlomDefault(razlomConfig, "quarantine.actionbar-message",
                        "&cВ зоне разлома действуют ограничения.",
                        "%prefix%&fВ зоне разлома действуют ограничения.");
                migrateRazlomDefault(razlomConfig, "messages.start",
                        "&cОбнаружена тектоническая активность! Эпицентр: &e%x%, %y%, %z%&c. Разлом откроется через &e%seconds% сек.",
                        "&fОбнаружена тектоническая активность! Эпицентр: &b%x%, %y%, %z%&f. Разлом откроется через &b%seconds% сек.");
                migrateRazlomDefault(razlomConfig, "messages.start-failed",
                        "&cНе удалось найти безопасную точку в мире world вне регионов. Повторите запуск позже.",
                        "&fНе удалось найти безопасную точку в мире &bworld&f вне регионов. Повторите запуск позже.");
                migrateRazlomDefault(razlomConfig, "messages.already-running",
                        "&cТектонический разлом уже запущен.",
                        "&fТектонический разлом уже запущен.");
                migrateRazlomDefault(razlomConfig, "messages.opened",
                        "&4&lТЕКТОНИЧЕСКИЙ РАЗЛОМ ОТКРЫТ! &cЗона карантина активирована.",
                        "&fРазлом открылся! Зона карантина активирована.");
                migrateRazlomDefault(razlomConfig, "messages.finished",
                        "&aТектонический разлом полностью схлопнулся. Зона карантина снята.",
                        "&fРазлом полностью схлопнулся. Зона карантина снята.");
                migrateRazlomDefault(razlomConfig, "messages.tp-success",
                        "&aВы телепортированы к эпицентру разлома.",
                        "&fВы телепортированы к эпицентру разлома.");
                migrateRazlomDefault(razlomConfig, "messages.no-event",
                        "&cСейчас нет активного разлома.",
                        "&fСейчас нет активного разлома.");
                migrateRazlomDefault(razlomConfig, "messages.status-active",
                        "&fРазлом: &e%x%, %y%, %z% &7| &e%status%",
                        "&fРазлом: &b%x%, %y%, %z% &8| &f%status%");
                migrateRazlomDefault(razlomConfig, "messages.quarantine-chat",
                        "&fВ зоне разлома &a(%radius% блоков) &cзапрещены команды, блоки, трезубцы, элитры и фейерверки!",
                        "%prefix%&fВ зоне разлома &b(%radius% блоков) &fдействуют ограничения.");
                if (!razlomConfig.contains("bossbar.fill-color")) {
                    razlomConfig.set("bossbar.fill-color", "BLUE");
                }
                razlomConfig.set("config-version", 5);
            }
            if (previousConfigVersion < 6) {
                if (!razlomConfig.contains("rift.surface-clearance-blocks")) {
                    razlomConfig.set("rift.surface-clearance-blocks", 2);
                }
                razlomConfig.set("config-version", 6);
            }
            if (previousConfigVersion < 7) {
                migrateRazlomDefault(razlomConfig, "messages.prefix",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» ",
                        "&b&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8» ");
                migrateRazlomDefault(razlomConfig, "bossbar.title",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» &fX: %x% Z: %z% &8| &b%time%",
                        "&l<blue-gradient>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</blue-gradient> &8» &fX: %x% Z: %z% &8| &b%time%");
                migrateRazlomDefault(razlomConfig, "bossbar.warning-title",
                        "<gradient:#28DCEB:#87B8FF>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</gradient> &8» &fСХЛОПЫВАЕТСЯ &8| &b%time%",
                        "&l<blue-gradient>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</blue-gradient> &8» &fСХЛОПЫВАЕТСЯ &8| &b%time%");
                if (Math.abs(razlomConfig.getDouble("instability.silverfish-chance", 49.0) - 49.0)
                        < 0.0001) {
                    razlomConfig.set("instability.silverfish-chance", 41.0);
                }
                razlomConfig.set("config-version", 7);
            }
            if (previousConfigVersion < 8) {
                migrateRazlomDefault(razlomConfig, "bossbar.title",
                        "&l<blue-gradient>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</blue-gradient> &8» &fX: %x% Z: %z% &8| &b%time%",
                        "&b&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8» &fX: %x% Z: %z% &8| &b%time%");
                migrateRazlomDefault(razlomConfig, "bossbar.warning-title",
                        "&l<blue-gradient>ТЕКТОНИЧЕСКИЙ РАЗЛОМ</blue-gradient> &8» &fСХЛОПЫВАЕТСЯ &8| &b%time%",
                        "&b&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8» &fСХЛОПЫВАЕТСЯ &8| &b%time%");
                if (!razlomConfig.contains("rift.spiders.follow-range")) {
                    razlomConfig.set("rift.spiders.follow-range", 30.0);
                }
                razlomConfig.set("config-version", 8);
            }
            if (previousConfigVersion < 9) {
                // Новые bossbar.format и bossbar.statuses автоматически добавляются
                // из defaults; не перезаписываем прежние пользовательские поля.
                razlomConfig.set("config-version", 9);
            }

            if (previousConfigVersion < 10) {
                // Добавлен отдельный настраиваемый текст запрета создания приватов.
                // Новое значение берётся из resource defaults; пользовательские поля сохранены.
                razlomConfig.set("config-version", 10);
            }

            saveRazlomConfig();
        } catch (IOException | NullPointerException exception) {
            getLogger().severe("Не удалось загрузить значения по умолчанию razlom.yml: "
                    + exception.getMessage());
        }
    }

    private void migrateRazlomDefault(FileConfiguration config, String path,
                                      String previousDefault, String newDefault) {
        if (previousDefault.equals(config.getString(path))) {
            config.set(path, newDefault);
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

    /**
     * Общий автоспавнер. Цикл выбора сохраняет веса и шансы редкости,
     * но выполняется только вне ночного окна 22:00–06:00 по Москве.
     */
    private void scheduleAutomaticAirdrops() {
        FileConfiguration schedulerConfig = airdropConfigs.get("airdrop1");
        if (schedulerConfig == null) {
            return;
        }

        long intervalMinutes = Math.max(1L,
                schedulerConfig.getLong("auto.interval-minutes", 60L));
        long delaySeconds = Math.max(0L,
                schedulerConfig.getLong("auto.start-delay-seconds", 3600L));
        long intervalMillis = intervalMinutes * 60_000L;
        long[] nextCycleAt = {System.currentTimeMillis() + delaySeconds * 1_000L};

        // Проверка раз в секунду позволяет автоматически возобновлять расписание
        // ровно после окончания ночного окна, не ожидая следующего часового цикла.
        automaticAirdropTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            if (now < nextCycleAt[0]) {
                return;
            }
            if (isAirdropRestTime()) {
                nextCycleAt[0] = nextAirdropAllowedTimeMillis();
                return;
            }

            nextCycleAt[0] = now + intervalMillis;
            if (airDropManagers.values().stream().anyMatch(AirDropManager::hasActiveEvent)) {
                return;
            }

            List<WeightedEvent> candidates = new ArrayList<>();
            double totalWeight = 0.0;
            for (String id : AIRDROP_IDS) {
                FileConfiguration config = airdropConfigs.get(id);
                if (config == null || !config.getBoolean("auto.enabled", true)) {
                    continue;
                }
                double weight = Math.max(0.0,
                        config.getDouble("auto.selection-weight", defaultSelectionWeight(id)));
                if (weight <= 0.0) {
                    continue;
                }
                candidates.add(new WeightedEvent(id, weight));
                totalWeight += weight;
            }
            if (candidates.isEmpty() || totalWeight <= 0.0) {
                return;
            }

            double selected = ThreadLocalRandom.current().nextDouble(totalWeight);
            String intendedId = candidates.get(candidates.size() - 1).id();
            double cursor = 0.0;
            for (WeightedEvent candidate : candidates) {
                cursor += candidate.weight();
                if (selected < cursor) {
                    intendedId = candidate.id();
                    break;
                }
            }

            FileConfiguration intendedConfig = airdropConfigs.get(intendedId);
            double chance = intendedConfig == null ? 0.0
                    : Math.max(0.0, Math.min(100.0,
                    intendedConfig.getDouble("auto.chance", defaultChance(intendedId))));
            boolean passed = ThreadLocalRandom.current().nextDouble(100.0) < chance;
            String selectedId = passed ? intendedId : fallbackAirdropId();

            AirDropManager selectedManager = airDropManagers.get(selectedId);
            if (selectedManager != null && !selectedManager.startAutomatic()) {
                getLogger().warning("Не удалось запустить автоматический аирдроп " + selectedId
                        + " (выбранный уровень: " + intendedId + ").");
            }
        }, 20L, 20L);
    }

    /**
     * Ночное окно задаётся по фиксированному московскому часовому поясу,
     * независимо от часового пояса машины, на которой запущен сервер.
     */
    public boolean isAirdropRestTime() {
        LocalTime time = ZonedDateTime.now(MOSCOW_ZONE).toLocalTime();
        return !time.isBefore(AIRDROP_REST_START) || time.isBefore(AIRDROP_REST_END);
    }

    private long nextAirdropAllowedTimeMillis() {
        ZonedDateTime now = ZonedDateTime.now(MOSCOW_ZONE);
        ZonedDateTime nextMorning = now.toLocalDate()
                .atTime(AIRDROP_REST_END).atZone(MOSCOW_ZONE);
        if (!nextMorning.isAfter(now)) {
            nextMorning = nextMorning.plusDays(1);
        }
        return nextMorning.toInstant().toEpochMilli();
    }

    private String fallbackAirdropId() {
        // Обычный — основной резервный вариант. Если его выключили,
        // используется самый низкий из оставшихся включённых уровней.
        for (String id : AIRDROP_IDS) {
            FileConfiguration config = airdropConfigs.get(id);
            if (config != null && config.getBoolean("auto.enabled", true)) {
                return id;
            }
        }
        return "airdrop1";
    }

    private double defaultSelectionWeight(String id) {
        return switch (id) {
            case "airdrop2" -> 3.0;
            case "airdrop3" -> 1.0;
            default -> 6.0;
        };
    }

    private double defaultChance(String id) {
        return switch (id) {
            case "airdrop2" -> 60.0;
            case "airdrop3" -> 35.0;
            default -> 100.0;
        };
    }

    private record WeightedEvent(String id, double weight) {
    }

    @Override
    public void onDisable() {
        if (automaticAirdropTask != null) {
            automaticAirdropTask.cancel();
        }
        if (razlomManager != null) {
            razlomManager.shutdown();
        }
        for (AirDropManager manager : airDropManagers.values()) {
            manager.shutdown();
        }
        getLogger().info("CW-AirDrop disabled.");
    }

    public Map<String, AirDropManager> getAirDropManagers() {
        return Map.copyOf(airDropManagers);
    }

    public RazlomManager getRazlomManager() {
        return razlomManager;
    }

}
