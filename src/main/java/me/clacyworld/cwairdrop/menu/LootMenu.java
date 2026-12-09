package me.clacyworld.cwairdrop.menu;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public final class LootMenu {

    public static final int PAGE_SIZE = 45;
    public static final int PREVIOUS_SLOT = 45;
    public static final int CLOSE_SLOT = 48;
    public static final int ADD_SLOT = 49;
    public static final int NEXT_SLOT = 53;

    private final JavaPlugin plugin;
    private final LootTable lootTable;

    public LootMenu(JavaPlugin plugin, LootTable lootTable) {
        this.plugin = plugin;
        this.lootTable = lootTable;
    }

    public void open(Player player, int requestedPage) {
        List<String> keys = lootTable.getKeys();
        int maxPage = Math.max(0, (keys.size() - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, maxPage));

        String title = plugin.getConfig().getString("loot.gui.title", "&8Настройка лута аирдропа");
        LootMenuHolder holder = new LootMenuHolder(page);
        Inventory inventory = Bukkit.createInventory(holder, 54, Text.component(title));
        holder.setInventory(inventory);

        ItemStack filler = button(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int slot = 45; slot < 54; slot++) {
            inventory.setItem(slot, filler);
        }

        int start = page * PAGE_SIZE;
        int end = Math.min(keys.size(), start + PAGE_SIZE);
        for (int index = start; index < end; index++) {
            String key = keys.get(index);
            ItemStack icon = lootTable.createDisplayItem(key);
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() && meta.getLore() != null
                        ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                lore.add("");
                lore.add(Text.legacy("&eШанс появления: &f" + formatChance(lootTable.getChance(key)) + "%"));
                lore.add(Text.legacy("&aПКМ &7— увеличить на 1%"));
                lore.add(Text.legacy("&cЛКМ &7— уменьшить на 1%"));
                lore.add(Text.legacy("&6Колесо мыши &7— удалить"));
                meta.setLore(lore);
                icon.setItemMeta(meta);
            }
            inventory.setItem(index - start, icon);
        }

        inventory.setItem(PREVIOUS_SLOT,
                button(Material.ARROW, "&eПредыдущая страница", List.of("&7Страница " + Math.max(1, page))));
        inventory.setItem(CLOSE_SLOT,
                button(Material.BARRIER, "&cЗакрыть меню", List.of("&7Закрыть инвентарь")));
        double defaultChance = plugin.getConfig().getDouble("loot.default-chance", 1.0);
        inventory.setItem(ADD_SLOT,
                button(Material.HOPPER, "&aДобавить предмет из руки", List.of(
                        "&7Возьмите предмет в основную руку.",
                        "&7Нажмите сюда, чтобы добавить его.",
                        "&7Шанс по умолчанию: &f" + formatChance(defaultChance) + "%"
                )));
        inventory.setItem(NEXT_SLOT,
                button(Material.ARROW, "&eСледующая страница", List.of("&7Страница " + (page + 2))));

        player.openInventory(inventory);
    }

    public String getKeyAt(int page, int slot) {
        if (slot < 0 || slot >= PAGE_SIZE) {
            return null;
        }
        List<String> keys = lootTable.getKeys();
        int index = page * PAGE_SIZE + slot;
        return index >= 0 && index < keys.size() ? keys.get(index) : null;
    }

    private ItemStack button(Material material, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.legacy(name));
            if (!loreLines.isEmpty()) {
                meta.setLore(loreLines.stream().map(Text::legacy).toList());
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private String formatChance(double value) {
        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }
        return String.format(java.util.Locale.US, "%.2f", value);
    }
}
