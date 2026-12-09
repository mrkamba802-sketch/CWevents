package me.clacyworld.cwairdrop.loot;

import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class LootTable {

    private final JavaPlugin plugin;

    public LootTable(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Создаёт содержимое одного аирдропа.
     *
     * chance — реальная вероятность первого появления каждой записи за событие.
     * Чтобы гарантировать заданное число наград, недостающие слоты заполняются
     * повторными случайными выборами из записей с положительным шансом.
     */
    public List<ItemStack> rollAirdropLoot(int minimumItems, int maximumItems) {
        int minimum = Math.max(1, minimumItems);
        int maximum = Math.max(minimum, maximumItems);
        int targetCount = ThreadLocalRandom.current().nextInt(minimum, maximum + 1);

        List<LootEntry> eligible = getEligibleEntries();
        if (eligible.isEmpty()) {
            plugin.getLogger().warning(
                    "Таблица лута пуста или у всех предметов chance <= 0. Фонтан лута будет пустым."
            );
            return List.of();
        }

        List<ItemStack> selected = new ArrayList<>();
        for (LootEntry entry : eligible) {
            if (ThreadLocalRandom.current().nextDouble(100.0) < entry.chance()) {
                selected.add(createStack(entry.key(), true));
            }
        }

        if (selected.size() > targetCount) {
            Collections.shuffle(selected);
            selected = new ArrayList<>(selected.subList(0, targetCount));
        }

        while (selected.size() < targetCount) {
            LootEntry chosen = weightedRandomEntry(eligible);
            selected.add(createStack(chosen.key(), true));
        }

        Collections.shuffle(selected);
        return selected;
    }

    public List<String> getKeys() {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("loot.items");
        if (section == null) {
            return List.of();
        }

        return section.getKeys(false).stream()
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    public double getChance(String key) {
        return plugin.getConfig().getDouble("loot.items." + key + ".chance", 0.0);
    }

    public boolean adjustChance(String key, double amount) {
        ConfigurationSection section = plugin.getConfig()
                .getConfigurationSection("loot.items." + key);
        if (section == null) {
            return false;
        }

        double current = section.getDouble("chance", 0.0);
        double updated = Math.max(0.0, Math.min(100.0, current + amount));
        section.set("chance", Math.round(updated * 100.0) / 100.0);
        plugin.saveConfig();
        return true;
    }

    public boolean remove(String key) {
        if (!plugin.getConfig().contains("loot.items." + key)) {
            return false;
        }

        plugin.getConfig().set("loot.items." + key, null);
        plugin.saveConfig();
        return true;
    }

    /**
     * Сохраняет предмет из руки игрока как новую запись таблицы лута.
     */
    public String addFromItem(ItemStack source, double chance) {
        if (source == null || source.getType().isAir()) {
            return null;
        }

        double safeChance = Math.max(0.0, Math.min(100.0, chance));
        ConfigurationSection root = plugin.getConfig().getConfigurationSection("loot.items");
        if (root == null) {
            root = plugin.getConfig().createSection("loot.items");
        }

        int nextId = 1;
        String key;
        do {
            key = "custom_" + nextId++;
        } while (root.contains(key));

        ConfigurationSection section = root.createSection(key);
        ItemStack copy = source.clone();
        Material material = copy.getType();
        section.set("material", material.name());
        section.set("chance", Math.round(safeChance * 100.0) / 100.0);
        section.set("amount.min", copy.getAmount());
        section.set("amount.max", copy.getAmount());

        ItemMeta meta = copy.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName()) {
                section.set("name", toAmpersandCodes(meta.getDisplayName()));
            }
            if (meta.hasLore() && meta.getLore() != null) {
                section.set("lore", meta.getLore().stream()
                        .map(this::toAmpersandCodes)
                        .toList());
            }

            Map<Enchantment, Integer> enchants;
            if (meta instanceof EnchantmentStorageMeta storedBook) {
                enchants = storedBook.getStoredEnchants();
            } else {
                enchants = meta.getEnchants();
            }

            if (!enchants.isEmpty()) {
                ConfigurationSection enchantSection = section.createSection("enchantments");
                for (Map.Entry<Enchantment, Integer> entry : enchants.entrySet()) {
                    enchantSection.set(entry.getKey().getKey().toString(), entry.getValue());
                }
            } else {
                section.set("enchantments", Map.of());
            }
        } else {
            section.set("enchantments", Map.of());
        }

        plugin.saveConfig();
        return key;
    }

    public ItemStack createDisplayItem(String key) {
        return createStack(key, false);
    }

    private List<LootEntry> getEligibleEntries() {
        List<LootEntry> entries = new ArrayList<>();
        ConfigurationSection root = plugin.getConfig().getConfigurationSection("loot.items");
        if (root == null) {
            return entries;
        }

        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }

            double chance = Math.max(0.0,
                    Math.min(100.0, section.getDouble("chance", 0.0)));
            if (chance <= 0.0) {
                continue;
            }

            Material material = Material.matchMaterial(section.getString("material", "STONE"));
            if (material == null || !material.isItem()) {
                plugin.getLogger().warning("Пропущен loot.items." + key
                        + ": неизвестный или не-item material.");
                continue;
            }
            entries.add(new LootEntry(key, chance));
        }
        return entries;
    }

    private LootEntry weightedRandomEntry(List<LootEntry> entries) {
        double totalWeight = entries.stream().mapToDouble(LootEntry::chance).sum();
        double selected = ThreadLocalRandom.current().nextDouble(totalWeight);
        double cursor = 0.0;

        for (LootEntry entry : entries) {
            cursor += entry.chance();
            if (selected < cursor) {
                return entry;
            }
        }
        return entries.get(entries.size() - 1);
    }

    private ItemStack createStack(String key, boolean randomAmount) {
        ConfigurationSection section = plugin.getConfig()
                .getConfigurationSection("loot.items." + key);
        if (section == null) {
            return new ItemStack(Material.STONE);
        }

        String materialName = section.getString("material", "STONE");
        Material material = Material.matchMaterial(materialName);
        if (material == null || !material.isItem()) {
            return new ItemStack(Material.STONE);
        }

        int minimum = Math.max(1, section.getInt("amount.min", 1));
        int maximum = Math.max(minimum, section.getInt("amount.max", minimum));
        minimum = Math.min(minimum, material.getMaxStackSize());
        maximum = Math.min(maximum, material.getMaxStackSize());
        int amount = randomAmount
                ? ThreadLocalRandom.current().nextInt(minimum, maximum + 1)
                : minimum;

        ItemStack stack = new ItemStack(material, amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }

        String name = section.getString("name");
        if (name != null && !name.isBlank()) {
            meta.setDisplayName(Text.legacy(name));
        }

        List<String> lore = section.getStringList("lore");
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(Text::legacy).toList());
        }

        ConfigurationSection enchantments = section.getConfigurationSection("enchantments");
        if (enchantments != null) {
            for (Map.Entry<String, Object> entry : enchantments.getValues(false).entrySet()) {
                int level;
                try {
                    level = Integer.parseInt(String.valueOf(entry.getValue()));
                } catch (NumberFormatException ignored) {
                    continue;
                }

                NamespacedKey enchantmentKey = NamespacedKey.fromString(entry.getKey());
                if (enchantmentKey == null) {
                    enchantmentKey = NamespacedKey.minecraft(entry.getKey());
                }
                Enchantment enchantment = Registry.ENCHANTMENT.get(enchantmentKey);
                if (enchantment == null || level < 1) {
                    plugin.getLogger().warning("Неизвестное зачарование в loot.items."
                            + key + ": " + entry.getKey());
                    continue;
                }

                if (meta instanceof EnchantmentStorageMeta storedBook) {
                    storedBook.addStoredEnchant(enchantment, level, true);
                } else {
                    meta.addEnchant(enchantment, level, true);
                }
            }
        }

        stack.setItemMeta(meta);
        return stack;
    }

    private String toAmpersandCodes(String input) {
        return input == null ? "" : input.replace('§', '&');
    }

    private record LootEntry(String key, double chance) {
    }
}
