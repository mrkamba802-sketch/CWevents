package me.clacyworld.cwairdrop.command;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.menu.LootMenu;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AirDropCommand implements CommandExecutor, TabCompleter {

    private static final List<String> AIRDROP_IDS = List.of("airdrop1", "airdrop2", "airdrop3");

    private final JavaPlugin plugin;
    private final Map<String, AirDropManager> airDropManagers;
    private final RazlomManager razlomManager;
    private final Map<String, LootMenu> lootMenus;
    private final Map<String, LootTable> lootTables;

    public AirDropCommand(JavaPlugin plugin,
                          Map<String, AirDropManager> airDropManagers,
                          RazlomManager razlomManager,
                          Map<String, LootMenu> lootMenus,
                          Map<String, LootTable> lootTables) {
        this.plugin = plugin;
        this.airDropManagers = Map.copyOf(airDropManagers);
        this.razlomManager = razlomManager;
        this.lootMenus = Map.copyOf(lootMenus);
        this.lootTables = Map.copyOf(lootTables);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "start" -> {
                if (!requireAdmin(sender)) return true;
                String event = args.length >= 2 ? normalizeEvent(args[1]) : "airdrop1";
                if (event == null) {
                    sendEventUsage(sender);
                } else if (event.equals("razlom")) {
                    razlomManager.startManual();
                } else {
                    AirDropManager selectedManager = airDropManagers.get(event);
                    boolean anotherAirdropIsActive = airDropManagers.entrySet().stream()
                            .anyMatch(entry -> !entry.getKey().equals(event)
                                    && entry.getValue().hasActiveEvent());
                    if (anotherAirdropIsActive) {
                        sendEventMessage(sender, selectedManager.getConfig(),
                                "messages.other-airdrop-running",
                                "&cДругой тип аирдропа уже активен.");
                    } else {
                        selectedManager.startManual();
                    }
                }
            }
            case "tp" -> {
                if (!requireAdmin(sender)) return true;
                if (!(sender instanceof Player player)) {
                    sendConfigured(sender, "messages.player-only",
                            "&cЭту команду может выполнить только игрок.");
                    return true;
                }
                String event = args.length >= 2 ? normalizeEvent(args[1]) : "airdrop1";
                if (event == null) {
                    sendEventUsage(sender);
                } else if (event.equals("razlom")) {
                    if (razlomManager.teleportToCenter(player)) {
                        sendEventMessage(sender, razlomManager.getConfig(),
                                "messages.tp-success", "&aВы телепортированы к разлому.");
                    } else {
                        sendEventMessage(sender, razlomManager.getConfig(),
                                "messages.no-event", "&cСейчас нет активного разлома.");
                    }
                } else {
                    AirDropManager manager = airDropManagers.get(event);
                    if (manager.teleportToDrop(player)) {
                        sendEventMessage(sender, manager.getConfig(),
                                "messages.tp-success", "&aВы телепортированы к аирдропу.");
                    } else {
                        sendEventMessage(sender, manager.getConfig(),
                                "messages.no-event", "&cСейчас нет активного аирдропа.");
                    }
                }
            }
            case "status" -> {
                for (String id : AIRDROP_IDS) {
                    airDropManagers.get(id).sendStatus(sender);
                }
                razlomManager.sendStatus(sender);
            }
            case "loot" -> {
                if (!requireAdmin(sender)) return true;
                handleLootMenu(sender, args);
            }
            case "create" -> {
                if (!requireAdmin(sender)) return true;
                handleCreateLoot(sender, args);
            }
            default -> sendHelp(sender);
        }
        return true;
    }

    /**
     * Новый синтаксис: /cwairdrop create <chance> <event>.
     * Старый синтаксис create loot <chance> <event> оставлен для совместимости.
     */
    private void handleCreateLoot(CommandSender sender, String[] args) {
        int chanceIndex;
        int eventIndex;
        if (args.length >= 2 && args[1].equalsIgnoreCase("loot")) {
            chanceIndex = 2;
            eventIndex = 3;
        } else {
            chanceIndex = 1;
            eventIndex = 2;
        }

        if (args.length <= chanceIndex) {
            sendConfigured(sender, "messages.loot-create-usage",
                    "&eИспользование: /cwairdrop create <шанс 0-100> <airdrop1|airdrop2|airdrop3|razlom>");
            return;
        }

        String event = args.length > eventIndex ? normalizeEvent(args[eventIndex]) : "airdrop1";
        if (event == null) {
            sendEventUsage(sender);
            return;
        }

        LootTable table = lootTables.get(event);
        if (table == null) {
            sendEventUsage(sender);
            return;
        }
        if (!(sender instanceof Player player)) {
            sendEventMessage(sender, table.getConfig(), "messages.player-only",
                    "&cЭту команду может выполнить только игрок.");
            return;
        }

        double chance;
        try {
            chance = Double.parseDouble(args[chanceIndex].replace(',', '.'));
        } catch (NumberFormatException exception) {
            sendEventMessage(sender, table.getConfig(), "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }
        if (!Double.isFinite(chance) || chance < 0.0 || chance > 100.0) {
            sendEventMessage(sender, table.getConfig(), "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }

        String key = table.addFromItem(player.getInventory().getItemInMainHand(), chance);
        if (key == null) {
            sendEventMessage(sender, table.getConfig(), "messages.loot-hold-item",
                    "&cВозьмите предмет в основную руку.");
            return;
        }

        String display = event.equals("razlom")
                ? "Тектонический разлом"
                : airDropManagers.get(event).getDisplayName();
        String fallback = "&aПредмет &f%item% &aдобавлен в лут &f%event% &aс шансом &f%chance%&a%.";
        String message = table.getConfig().getString("messages.loot-added", fallback)
                .replace("%item%", key)
                .replace("%event%", display)
                .replace("%chance%", format(chance));
        sender.sendMessage(Text.component(table.getConfig().getString("messages.prefix", "") + message));
    }

    private void handleLootMenu(CommandSender sender, String[] args) {
        if (args.length < 2 || !args[1].equalsIgnoreCase("menu")) {
            sendConfigured(sender, "messages.loot-menu-usage",
                    "&eИспользование: /cwairdrop loot menu <airdrop1|airdrop2|airdrop3|razlom>");
            return;
        }

        String event = args.length >= 3 ? normalizeEvent(args[2]) : "airdrop1";
        if (event == null || !lootMenus.containsKey(event)) {
            sendEventUsage(sender);
            return;
        }

        if (!(sender instanceof Player player)) {
            LootTable table = lootTables.get(event);
            sendEventMessage(sender, table.getConfig(), "messages.player-only",
                    "&cЭту команду может выполнить только игрок.");
            return;
        }
        lootMenus.get(event).open(player, 0);
    }

    private String normalizeEvent(String input) {
        String value = input.toLowerCase(Locale.ROOT);
        return switch (value) {
            case "airdrop", "drop", "normal", "обычный", "1", "airdrop1" -> "airdrop1";
            case "rare", "редкий", "2", "airdrop2" -> "airdrop2";
            case "legendary", "легендарный", "3", "airdrop3" -> "airdrop3";
            case "razlom", "rift", "разлом" -> "razlom";
            default -> null;
        };
    }

    private void sendEventMessage(CommandSender sender,
                                  org.bukkit.configuration.file.FileConfiguration config,
                                  String path, String fallback) {
        String prefix = config.getString("messages.prefix", "");
        sender.sendMessage(Text.component(prefix + config.getString(path, fallback)));
    }

    private void sendConfigured(CommandSender sender, String path, String fallback) {
        org.bukkit.configuration.file.FileConfiguration config =
                airDropManagers.get("airdrop1").getConfig();
        sendEventMessage(sender, config, path, fallback);
    }

    private void sendEventUsage(CommandSender sender) {
        sendConfigured(sender, "messages.event-usage",
                "&eУкажите событие: &fairdrop1 &7, &6airdrop2 &7, &cairdrop3 &7или &4razlom&e.");
    }

    private void sendHelp(CommandSender sender) {
        List<String> lines = airDropManagers.get("airdrop1").getConfig().getStringList("messages.help");
        if (lines.isEmpty()) {
            lines = List.of(
                    "&aОбычный Аирдроп: &f/cwairdrop start airdrop1",
                    "&6Редкий Аирдроп: &f/cwairdrop start airdrop2",
                    "&cЛегендарный Аирдроп: &f/cwairdrop start airdrop3",
                    "&4Тектонический разлом: &f/cwairdrop start razlom",
                    "&e/cwairdrop create <шанс> <название>",
                    "&e/cwairdrop loot menu <название>",
                    "&e/cwairdrop tp <название>",
                    "&e/cwairdrop status"
            );
        }
        for (String line : lines) {
            sender.sendMessage(Text.component(line));
        }
    }

    private boolean requireAdmin(CommandSender sender) {
        if (sender.hasPermission(AirDropManager.ADMIN_PERMISSION)) {
            return true;
        }
        sendConfigured(sender, "messages.admin-only",
                "&cЭта команда доступна только администраторам.");
        return false;
    }

    private String format(double value) {
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return String.format(Locale.US, "%.2f", value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (args.length == 1) {
            return List.of("start", "tp", "status", "create", "loot").stream()
                    .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("start")
                || args[0].equalsIgnoreCase("tp"))) {
            return eventChoices(args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("create")
                && args[1].equalsIgnoreCase("loot")) {
            return List.of("1", "5", "10", "25", "50", "100").stream()
                    .filter(value -> value.startsWith(args[2]))
                    .toList();
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("create")
                && args[1].equalsIgnoreCase("loot")) {
            return eventChoices(args[3]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("create")) {
            return List.of("1", "5", "10", "25", "50", "100").stream()
                    .filter(value -> value.startsWith(args[1]))
                    .toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("create")) {
            return eventChoices(args[2]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("loot")) {
            return List.of("menu");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("loot")
                && args[1].equalsIgnoreCase("menu")) {
            return eventChoices(args[2]);
        }
        return List.of();
    }

    private List<String> eventChoices(String prefix) {
        List<String> choices = new ArrayList<>(AIRDROP_IDS);
        choices.add("razlom");
        return choices.stream()
                .filter(value -> value.startsWith(prefix.toLowerCase(Locale.ROOT)))
                .toList();
    }
}
