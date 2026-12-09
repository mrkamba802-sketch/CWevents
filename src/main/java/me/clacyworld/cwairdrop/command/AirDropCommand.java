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

import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AirDropCommand implements CommandExecutor, TabCompleter {

    private final JavaPlugin plugin;
    private final AirDropManager airDropManager;
    private final RazlomManager razlomManager;
    private final Map<String, LootMenu> lootMenus;
    private final Map<String, LootTable> lootTables;

    public AirDropCommand(JavaPlugin plugin, AirDropManager airDropManager,
                          RazlomManager razlomManager,
                          Map<String, LootMenu> lootMenus,
                          Map<String, LootTable> lootTables) {
        this.plugin = plugin;
        this.airDropManager = airDropManager;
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
                String event = args.length >= 2 ? normalizeEvent(args[1]) : "airdrop";
                if (event == null) {
                    sendEventUsage(sender);
                } else if (event.equals("airdrop")) {
                    airDropManager.startManual();
                } else {
                    razlomManager.startManual();
                }
            }
            case "tp" -> {
                if (!requireAdmin(sender)) return true;
                if (!(sender instanceof Player player)) {
                    sendConfigured(sender, "messages.player-only",
                            "&cЭту команду может выполнить только игрок.");
                    return true;
                }
                String event = args.length >= 2 ? normalizeEvent(args[1]) : "airdrop";
                if (event == null) {
                    sendEventUsage(sender);
                } else {
                    boolean teleported = event.equals("airdrop")
                            ? airDropManager.teleportToDrop(player)
                            : razlomManager.teleportToCenter(player);
                    if (teleported) {
                        if (event.equals("razlom")) {
                            sender.sendMessage(Text.component(
                                    razlomManager.getConfig().getString("messages.prefix", "")
                                            + razlomManager.getConfig().getString("messages.tp-success",
                                            "&aВы телепортированы к эпицентру разлома.")));
                        } else {
                            sendConfigured(sender, "messages.tp-success",
                                    "&aВы телепортированы к аирдропу.");
                        }
                    } else if (event.equals("razlom")) {
                        sender.sendMessage(Text.component(razlomManager.getConfig().getString("messages.prefix", "")
                                + razlomManager.getConfig().getString("messages.no-event",
                                "&cСейчас нет активного разлома.")));
                    } else {
                        sendConfigured(sender, "messages.no-event",
                                "&cСейчас активного аирдропа нет.");
                    }
                }
            }
            case "status" -> {
                airDropManager.sendStatus(sender);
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

    private void handleCreateLoot(CommandSender sender, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("loot")) {
            sendConfigured(sender, "messages.loot-create-usage",
                    "&eИспользование: /cwairdrop create loot <шанс 0-100> <airdrop|razlom>");
            return;
        }

        String event = args.length >= 4 ? normalizeEvent(args[3]) : "airdrop";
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
            sendEventMessage(sender, table, "messages.player-only",
                    "&cЭту команду может выполнить только игрок.");
            return;
        }

        double chance;
        try {
            chance = Double.parseDouble(args[2].replace(',', '.'));
        } catch (NumberFormatException exception) {
            sendEventMessage(sender, table, "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }
        if (!Double.isFinite(chance) || chance < 0.0 || chance > 100.0) {
            sendEventMessage(sender, table, "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }

        String key = table.addFromItem(player.getInventory().getItemInMainHand(), chance);
        if (key == null) {
            sendEventMessage(sender, table, "messages.loot-hold-item",
                    "&cВозьмите предмет в основную руку.");
            return;
        }

        String fallback = plugin.getConfig().getString("messages.loot-added",
                "&aПредмет &f%item% &aдобавлен в лут с шансом &f%chance%%%&a.");
        String message = table.getConfig().getString("messages.loot-added", fallback)
                .replace("%item%", key)
                .replace("%chance%", format(chance));
        sender.sendMessage(Text.component(table.getConfig().getString("messages.prefix",
                plugin.getConfig().getString("messages.prefix", "")) + message));
    }

    private void handleLootMenu(CommandSender sender, String[] args) {
        if (args.length < 2 || !args[1].equalsIgnoreCase("menu")) {
            sendConfigured(sender, "messages.loot-menu-usage",
                    "&eИспользование: /cwairdrop loot menu <airdrop|razlom>");
            return;
        }

        String event = args.length >= 3 ? normalizeEvent(args[2]) : "airdrop";
        if (event == null || !lootMenus.containsKey(event)) {
            sendEventUsage(sender);
            return;
        }
        LootTable table = lootTables.get(event);
        if (!(sender instanceof Player player)) {
            sendEventMessage(sender, table, "messages.player-only",
                    "&cЭту команду может выполнить только игрок.");
            return;
        }
        lootMenus.get(event).open(player, 0);
    }

    private String normalizeEvent(String input) {
        String value = input.toLowerCase(Locale.ROOT);
        return switch (value) {
            case "airdrop", "drop", "груз" -> "airdrop";
            case "razlom", "rift", "разлом" -> "razlom";
            default -> null;
        };
    }

    private void sendEventMessage(CommandSender sender, LootTable table,
                                   String path, String fallback) {
        String prefix = table.getConfig().getString("messages.prefix",
                plugin.getConfig().getString("messages.prefix", ""));
        sender.sendMessage(Text.component(prefix + table.getConfig().getString(path,
                plugin.getConfig().getString(path, fallback))));
    }

    private void sendConfigured(CommandSender sender, String path, String fallback) {
        sender.sendMessage(Text.component(plugin.getConfig().getString("messages.prefix", "")
                + plugin.getConfig().getString(path, fallback)));
    }

    private void sendEventUsage(CommandSender sender) {
        sender.sendMessage(Text.component(plugin.getConfig().getString("messages.prefix", "")
                + "&eУкажите событие: &fairdrop &7или &frazlom&e."));
    }

    private void sendHelp(CommandSender sender) {
        for (String line : plugin.getConfig().getStringList("messages.help")) {
            sender.sendMessage(Text.component(line));
        }
    }

    private boolean requireAdmin(CommandSender sender) {
        if (sender.hasPermission(AirDropManager.ADMIN_PERMISSION)) {
            return true;
        }
        sendConfigured(sender, "messages.admin-only", "&cЭта команда доступна только администраторам.");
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
            return List.of("airdrop", "razlom").stream()
                    .filter(value -> value.startsWith(args[1].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("create")) {
            return List.of("loot");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("loot")) {
            return List.of("menu");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("loot")
                && args[1].equalsIgnoreCase("menu")) {
            return List.of("airdrop", "razlom").stream()
                    .filter(value -> value.startsWith(args[2].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("create")
                && args[1].equalsIgnoreCase("loot")) {
            return List.of("1", "4", "10", "25", "50", "100").stream()
                    .filter(value -> value.startsWith(args[2]))
                    .toList();
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("create")
                && args[1].equalsIgnoreCase("loot")) {
            return List.of("airdrop", "razlom").stream()
                    .filter(value -> value.startsWith(args[3].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        return List.of();
    }
}
