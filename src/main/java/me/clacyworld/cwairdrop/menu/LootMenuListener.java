package me.clacyworld.cwairdrop.menu;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public final class LootMenuListener implements Listener {

    private final JavaPlugin plugin;
    private final LootMenu menu;
    private final LootTable lootTable;

    public LootMenuListener(JavaPlugin plugin, LootMenu menu, LootTable lootTable) {
        this.plugin = plugin;
        this.menu = menu;
        this.lootTable = lootTable;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof LootMenuHolder holder)
                || !menu.getEventId().equals(holder.getEventId())) {
            return;
        }

        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= event.getView().getTopInventory().getSize()) {
            return;
        }

        if (rawSlot < LootMenu.PAGE_SIZE) {
            String key = menu.getKeyAt(holder.getPage(), rawSlot);
            if (key == null) {
                return;
            }

            if (event.getClick() == ClickType.RIGHT) {
                double step = Math.max(0.01,
                        lootTable.getConfig().getDouble("loot.gui.chance-step", 1.0));
                if (lootTable.adjustChance(key, step)) {
                    sendConfigured(player, "messages.loot-menu-chance-up",
                            "&aШанс &f%item% &aувеличен. Теперь: &f%chance%%.",
                            key, format(lootTable.getChance(key)));
                }
                reopen(player, holder.getPage());
            } else if (event.getClick() == ClickType.LEFT) {
                double step = Math.max(0.01,
                        lootTable.getConfig().getDouble("loot.gui.chance-step", 1.0));
                if (lootTable.adjustChance(key, -step)) {
                    sendConfigured(player, "messages.loot-menu-chance-down",
                            "&eШанс &f%item% &eуменьшен. Теперь: &f%chance%%.",
                            key, format(lootTable.getChance(key)));
                }
                reopen(player, holder.getPage());
            } else if (event.getClick() == ClickType.MIDDLE
                    || event.getClick() == ClickType.SHIFT_LEFT
                    || event.getClick() == ClickType.SHIFT_RIGHT) {
                if (lootTable.remove(key)) {
                    sendConfigured(player, "messages.loot-menu-removed",
                            "&cПредмет &f%item% &cудалён из таблицы лута.", key, "");
                }
                reopen(player, holder.getPage());
            }
            return;
        }

        if (rawSlot == LootMenu.PREVIOUS_SLOT) {
            reopen(player, holder.getPage() - 1);
        } else if (rawSlot == LootMenu.CLOSE_SLOT) {
            player.closeInventory();
        } else if (rawSlot == LootMenu.ADD_SLOT) {
            ItemStack hand = player.getInventory().getItemInMainHand();
            double defaultChance = lootTable.getConfig().getDouble("loot.default-chance", 1.0);
            String key = lootTable.addFromItem(hand, defaultChance);
            if (key == null) {
                player.sendMessage(Text.component(lootTable.getConfig().getString("messages.prefix",
                        lootTable.getConfig().getString("messages.prefix", ""))
                        + lootTable.getConfig().getString("messages.loot-hold-item",
                        lootTable.getConfig().getString("messages.loot-hold-item",
                        "&cВозьмите предмет в основную руку."))));
            } else {
                sendConfigured(player, "messages.loot-menu-added",
                        "&aПредмет &f%item% &aдобавлен с шансом &f%chance%%.",
                        key, format(defaultChance));
            }
            reopen(player, holder.getPage());
        } else if (rawSlot == LootMenu.NEXT_SLOT) {
            reopen(player, holder.getPage() + 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof LootMenuHolder holder
                && menu.getEventId().equals(holder.getEventId())) {
            event.setCancelled(true);
        }
    }

    private void sendConfigured(Player player, String path, String fallback,
                                String item, String chance) {
        String message = lootTable.getConfig().getString(path,
                lootTable.getConfig().getString(path, fallback))
                .replace("%item%", item)
                .replace("%chance%", chance);
        String prefix = lootTable.getConfig().getString("messages.prefix",
                lootTable.getConfig().getString("messages.prefix", ""));
        player.sendMessage(Text.component(prefix + message));
    }

    private void reopen(Player player, int page) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                menu.open(player, page);
            }
        });
    }

    private String format(double value) {
        return String.format(java.util.Locale.US, "%.2f", value);
    }
}
