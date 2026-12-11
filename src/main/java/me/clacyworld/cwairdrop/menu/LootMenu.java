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
    public static final int PAGE_INFO_SLOT = 50;
    public static final int NEXT_SLOT = 53;

    private final LootTable lootTable;
    private final String eventId;

    public LootMenu(LootTable lootTable, String eventId) {
        this.lootTable = lootTable;
        this.eventId = eventId;
    }

    public String getEventId() {
        return eventId;
    }

    public int getPageCount() {
        return Math.max(1, (lootTable.getKeys().size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    public void open(Player player, int requestedPage) {
        List<String> keys = lootTable.getKeys();
        int pageCount = Math.max(1, (keys.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int maxPage = pageCount - 1;
        int page = Math.max(0, Math.min(requestedPage, maxPage));

        String title = lootTable.getConfig().getString("loot.gui.title", "&8Настройка лута аирдропа");
        LootMenuHolder holder = new LootMenuHolder(page, eventId);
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
                lore.add(Text.legacy(lootTable.getConfig().getString(
                        "loot.gui.entry-chance-lore", "&eШанс появления: &f%chance%%"
                ).replace("%chance%", formatChance(lootTable.getChance(key)))));
                lore.add(Text.legacy(lootTable.getConfig().getString(
                        "loot.gui.entry-increase-lore", "&aПКМ &7— увеличить шанс"
                )));
                lore.add(Text.legacy(lootTable.getConfig().getString(
                        "loot.gui.entry-decrease-lore", "&cЛКМ &7— уменьшить шанс"
                )));
                lore.add(Text.legacy(lootTable.getConfig().getString(
                        "loot.gui.entry-remove-lore", "&6Колесо мыши / Shift+ЛКМ &7— удалить"
                )));
                meta.setLore(lore);
                icon.setItemMeta(meta);
            }
            inventory.setItem(index - start, icon);
        }

        inventory.setItem(PREVIOUS_SLOT,
                button(page > 0 ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
                        page > 0
                                ? lootTable.getConfig().getString("loot.gui.previous-button-name", "&eПредыдущая страница")
                                : "&8Первая страница",
                        List.of(page > 0
                                ? lootTable.getConfig().getString("loot.gui.previous-button-lore", "&7Перейти назад")
                                : "&7Вы уже на первой странице")));
        inventory.setItem(CLOSE_SLOT,
                button(Material.BARRIER,
                        lootTable.getConfig().getString("loot.gui.close-button-name", "&cЗакрыть меню"),
                        List.of(lootTable.getConfig().getString("loot.gui.close-button-lore", "&7Закрыть инвентарь"))));
        double defaultChance = lootTable.getConfig().getDouble("loot.default-chance", 1.0);
        List<String> addLore = lootTable.getConfig().getStringList("loot.gui.add-button-lore");
        if (addLore.isEmpty()) {
            addLore = List.of("&7Возьмите предмет в основную руку.",
                    "&7Нажмите сюда, чтобы добавить его.",
                    "&7Шанс по умолчанию: &f%chance%%");
        }
        List<String> renderedAddLore = addLore.stream()
                .map(line -> line.replace("%chance%", formatChance(defaultChance)))
                .toList();
        inventory.setItem(ADD_SLOT,
                button(Material.HOPPER,
                        lootTable.getConfig().getString("loot.gui.add-button-name", "&aДобавить предмет из руки"),
                        renderedAddLore));
        inventory.setItem(PAGE_INFO_SLOT,
                button(Material.PAPER,
                        "&bСтраница &f" + (page + 1) + " &7из &f" + pageCount,
                        List.of("&7Всего предметов: &f" + keys.size())));
        inventory.setItem(NEXT_SLOT,
                button(page + 1 < pageCount ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
                        page + 1 < pageCount
                                ? lootTable.getConfig().getString("loot.gui.next-button-name", "&eСледующая страница")
                                : "&8Последняя страница",
                        List.of(page + 1 < pageCount
                                ? lootTable.getConfig().getString("loot.gui.next-button-lore", "&7Перейти вперёд")
                                : "&7Больше страниц нет")));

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
