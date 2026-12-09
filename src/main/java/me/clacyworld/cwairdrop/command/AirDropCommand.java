package me.clacyworld.cwairdrop.command;

import me.clacyworld.cwairdrop.manager.AirDropManager;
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

    public AirDropCommand(JavaPlugin plugin, AirDropManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "start" -> {
                if (!requireAdmin(sender)) {
                    return true;
                }
                manager.startManual();
            }
            case "tp" -> {
                if (!requireAdmin(sender)) {
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Text.component(plugin.getConfig().getString(
                            "messages.player-only", "&cЭту команду может выполнить только игрок."
                    )));
                    return true;
                }
                if (manager.teleportToDrop(player)) {
                    sender.sendMessage(Text.component(plugin.getConfig().getString(
                            "messages.tp-success", "&aВы телепортированы к аирдропу."
                    )));
                } else {
                    sender.sendMessage(Text.component(plugin.getConfig().getString(
                            "messages.no-event", "&cСейчас активного аирдропа нет."
                    )));
                }
            }
            case "status" -> manager.sendStatus(sender);
            default -> sendHelp(sender);
        }
        return true;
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
        sender.sendMessage(Text.component(plugin.getConfig().getString(
                "messages.admin-only", "&cЭта команда доступна только администраторам."
        )));
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (args.length == 1) {
            return List.of("start", "tp", "status").stream()
                    .filter(value -> value.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        return List.of();
    }
}
