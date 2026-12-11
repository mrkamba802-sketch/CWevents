package me.clacyworld.cwairdrop.loot;

import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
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

/**
 * Независимая таблица лута, привязанная к конкретному файлу и корневому разделу.
 */
public final class LootTable {

    private final JavaPlugin plugin;
    private final FileConfiguration config;
    private final String rootPath;
    private final Runnable saveAction;

    public LootTable(JavaPlugin plugin, FileConfiguration config, String rootPath,
                     Runnable saveAction) {
        this.plugin = plugin;
        this.config = config;
        this.rootPath = rootPath + ".items";
        this.saveAction = saveAction;
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public List<ItemStack> rollAirdropLoot(int minimumItems, int maximumItems) {
        int minimum = Math.max(1, minimumItems);
        int maximum = Math.max(minimum, maximumItems);
        int targetCount = ThreadLocalRandom.current().nextInt(minimum, maximum + 1);

        List<LootEntry> eligible = getEligibleEntries();
        if (eligible.isEmpty()) {
            plugin.getLogger().warning("Таблица лута " + rootPath
                    + " пуста или у всех предметов chance <= 0.");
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
            selected.add(createStack(weightedRandomEntry(eligible).key(), true));
        }
        Collections.shuffle(selected);
        return selected;
    }

    public List<String> getKeys() {
        ConfigurationSection section = config.getConfigurationSection(rootPath);
        if (section == null) {
            return List.of();
        }
        return section.getKeys(false).stream()
                // Config defaults are inherited by the live configuration. A null assignment
                // can therefore reveal the bundled default again; a persisted tombstone hides it.
                .filter(key -> !config.getBoolean(path(key) + ".deleted", false))
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    public double getChance(String key) {
        return config.getDouble(path(key) + ".chance", 0.0);
    }

    public boolean adjustChance(String key, double amount) {
        ConfigurationSection section = config.getConfigurationSection(path(key));
        if (section == null) {
            return false;
        }
        double current = section.getDouble("chance", 0.0);
        double updated = Math.max(0.0, Math.min(100.0, current + amount));
        section.set("chance", Math.round(updated * 100.0) / 100.0);
        saveAction.run();
        return true;
    }

    public boolean remove(String key) {
        if (!config.contains(path(key))
                || config.getBoolean(path(key) + ".deleted", false)) {
            return false;
        }
        // Do not remove the whole section: bundled defaults would become visible again
        // and the menu could render an empty/default item (often STONE) in its place.
        config.set(path(key) + ".deleted", true);
        saveAction.run();
        return true;
    }

    public String addFromItem(ItemStack source, double chance) {
        if (source == null || source.getType().isAir()) {
            return null;
        }

        double safeChance = Math.max(0.0, Math.min(100.0, chance));
        ConfigurationSection root = config.getConfigurationSection(rootPath);
        if (root == null) {
            root = config.createSection(rootPath);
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

        // Сохраняем полный ItemStack с родным ItemMeta Bukkit.
        // Это покрывает зелья, стрелы с эффектами, броню, trim,
        // зачарования, атрибуты, книги и остальные данные предмета.
        section.set("item-stack", copy.clone());

        ItemMeta meta = copy.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName()) {
                section.set("name", toAmpersandCodes(meta.getDisplayName()));
            }
            if (meta.hasLore() && meta.getLore() != null) {
                section.set("lore", meta.getLore().stream().map(this::toAmpersandCodes).toList());
            }
            Map<Enchantment, Integer> enchants = meta instanceof EnchantmentStorageMeta storedBook
                    ? storedBook.getStoredEnchants() : meta.getEnchants();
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

        saveAction.run();
        return key;
    }

    public ItemStack createDisplayItem(String key) {
        return createStack(key, false);
    }

    private List<LootEntry> getEligibleEntries() {
        List<LootEntry> entries = new ArrayList<>();
        ConfigurationSection root = config.getConfigurationSection(rootPath);
        if (root == null) {
            return entries;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null || section.getBoolean("deleted", false)) {
                continue;
            }
            double chance = Math.max(0.0, Math.min(100.0, section.getDouble("chance", 0.0)));
            if (chance <= 0.0) {
                continue;
            }
            Material material = Material.matchMaterial(section.getString("material", "STONE"));
            if (material == null || !material.isItem()) {
                plugin.getLogger().warning("Пропущен " + path(key)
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
        ConfigurationSection section = config.getConfigurationSection(path(key));
        if (section == null) {
            return new ItemStack(Material.STONE);
        }
        // Приоритет у полного сериализованного предмета: специальные метаданные
        // не пересоздаются вручную и не теряются при выпадении лута.
        ItemStack serialized = section.getItemStack("item-stack");
        if (serialized != null && !serialized.getType().isAir()) {
            ItemStack restored = serialized.clone();
            Material restoredType = restored.getType();
            int minimumAmount = Math.max(1, section.getInt("amount.min", restored.getAmount()));
            int maximumAmount = Math.max(minimumAmount,
                    section.getInt("amount.max", minimumAmount));
            minimumAmount = Math.min(minimumAmount, restoredType.getMaxStackSize());
            maximumAmount = Math.min(maximumAmount, restoredType.getMaxStackSize());
            int restoredAmount = randomAmount
                    ? ThreadLocalRandom.current().nextInt(minimumAmount, maximumAmount + 1)
                    : minimumAmount;
            restored.setAmount(restoredAmount);
            return restored;
        }

        // Совместимость с предметами, сохранёнными старыми версиями плагина.
        Material material = Material.matchMaterial(section.getString("material", "STONE"));
        if (material == null || !material.isItem()) {
            return new ItemStack(Material.STONE);
        }

        int minimum = Math.max(1, section.getInt("amount.min", 1));
        int maximum = Math.max(minimum, section.getInt("amount.max", minimum));
        minimum = Math.min(minimum, material.getMaxStackSize());
        maximum = Math.min(maximum, material.getMaxStackSize());
        int amount = randomAmount
                ? ThreadLocalRandom.current().nextInt(minimum, maximum + 1) : minimum;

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
                    plugin.getLogger().warning("Неизвестное зачарование в " + path(key)
                            + ": " + entry.getKey());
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

    private String path(String key) {
        return rootPath + "." + key;
    }

    private String toAmpersandCodes(String input) {
        return input == null ? "" : input.replace('§', '&');
    }

    private record LootEntry(String key, double chance) {
    }
}
