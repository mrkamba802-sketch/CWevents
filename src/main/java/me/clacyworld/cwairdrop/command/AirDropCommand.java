package me.clacyworld.cwairdrop.command;

import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.menu.LootMenu;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class AirDropCommand implements CommandExecutor, TabCompleter {

    private final JavaPlugin plugin;
    private final AirDropManager manager;
    private final LootMenu lootMenu;

    public AirDropCommand(JavaPlugin plugin, AirDropManager manager, LootMenu lootMenu) {
        this.plugin = plugin;
        this.manager = manager;
        this.lootMenu = lootMenu;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "start" -> {
                if (requireAdmin(sender)) {
                    manager.startManual();
                }
            }
            case "tp" -> {
                if (!requireAdmin(sender)) {
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sendConfigured(sender, "messages.player-only",
                            "&cЭту команду может выполнить только игрок.");
                    return true;
                }
                if (manager.teleportToDrop(player)) {
                    sendConfigured(sender, "messages.tp-success", "&aВы телепортированы к аирдропу.");
                } else {
                    sendConfigured(sender, "messages.no-event", "&cСейчас активного аирдропа нет.");
                }
            }
            case "status" -> manager.sendStatus(sender);
            case "loot" -> {
                if (!requireAdmin(sender)) {
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("menu")) {
                    if (!(sender instanceof Player player)) {
                        sendConfigured(sender, "messages.player-only",
                                "&cЭту команду может выполнить только игрок.");
                        return true;
                    }
                    lootMenu.open(player, 0);
                } else {
                    sendConfigured(sender, "messages.loot-menu-usage",
                            "&eИспользование: /cwairdrop loot menu");
                }
            }
            case "create" -> {
                if (!requireAdmin(sender)) {
                    return true;
                }
                handleCreateLoot(sender, args);
            }
            default -> sendHelp(sender);
        }
        return true;
    }

    private void handleCreateLoot(CommandSender sender, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("loot")) {
            sendConfigured(sender, "messages.loot-create-usage",
                    "&eИспользование: /cwairdrop create loot <шанс 0-100>");
            return;
        }
        if (!(sender instanceof Player player)) {
            sendConfigured(sender, "messages.player-only",
                    "&cЭту команду может выполнить только игрок.");
            return;
        }

        double chance;
        try {
            chance = Double.parseDouble(args[2].replace(',', '.'));
        } catch (NumberFormatException exception) {
            sendConfigured(sender, "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }

        if (!Double.isFinite(chance) || chance < 0.0 || chance > 100.0) {
            sendConfigured(sender, "messages.loot-invalid-chance",
                    "&cУкажите число от 0 до 100.");
            return;
        }

        String key = manager.getLootTable().addFromItem(
                player.getInventory().getItemInMainHand(), chance
        );
        if (key == null) {
            sendConfigured(sender, "messages.loot-hold-item",
                    "&cВозьмите предмет в основную руку.");
            return;
        }

        String message = plugin.getConfig().getString("messages.loot-added",
                "&aПредмет &f%item% &aдобавлен в лут с шансом &f%chance%%%&a.");
        message = message.replace("%item%", key)
                .replace("%chance%", format(chance));
        sender.sendMessage(Text.component(plugin.getConfig().getString("messages.prefix", "")
                + message));
    }

    private void sendConfigured(CommandSender sender, String path, String fallback) {
        sender.sendMessage(Text.component(plugin.getConfig().getString("messages.prefix", "")
                + plugin.getConfig().getString(path, fallback)));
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
        sendConfigured(sender, "messages.admin-only",
                "&cЭта команда доступна только администраторам.");
        return false;
    }

    private String format(double value) {
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return String.format(java.util.Locale.US, "%.2f", value);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (args.length == 1) {
            return List.of("start", "tp", "status", "create", "loot").stream()
                    .filter(value -> value.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("create")) {
            return List.of("loot").stream()
                    .filter(value -> value.startsWith(args[1].toLowerCase()))
                    .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("loot")) {
            return List.of("menu").stream()
                    .filter(value -> value.startsWith(args[1].toLowerCase()))
                    .toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("create")
                && args[1].equalsIgnoreCase("loot")) {
            return List.of("1", "4", "10", "25", "50", "100").stream()
                    .filter(value -> value.startsWith(args[2]))
                    .toList();
        }
        return List.of();
    }
}
