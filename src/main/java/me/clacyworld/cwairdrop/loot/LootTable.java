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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class LootTable {

    private final JavaPlugin plugin;

    public LootTable(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Каждый предмет проверяется отдельно как процентный шанс на один импульс фонтана.
     * Поэтому за один импульс может выпасть несколько видов предметов или ни одного.
     */
    public List<ItemStack> rollBurst() {
        List<ItemStack> result = new ArrayList<>();
        ConfigurationSection items = plugin.getConfig().getConfigurationSection("loot.items");
        if (items == null) {
            return result;
        }

        for (String key : items.getKeys(false)) {
            ConfigurationSection section = items.getConfigurationSection(key);
            if (section == null) {
                continue;
            }

            double chance = Math.max(0.0, Math.min(100.0, section.getDouble("chance", 0.0)));
            if (ThreadLocalRandom.current().nextDouble(100.0) >= chance) {
                continue;
            }

            String materialName = section.getString("material", "STONE");
            Material material = Material.matchMaterial(materialName == null ? "STONE" : materialName);
            if (material == null || !material.isItem()) {
                plugin.getLogger().warning("Пропущен loot.items." + key
                        + ": неизвестный или не-item material " + materialName);
                continue;
            }

            int minimum = Math.max(1, section.getInt("amount.min", 1));
            int maximum = Math.max(minimum, section.getInt("amount.max", minimum));
            int amount = ThreadLocalRandom.current().nextInt(minimum, maximum + 1);
            amount = Math.min(amount, material.getMaxStackSize());

            ItemStack stack = new ItemStack(material, amount);
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                String displayName = section.getString("name");
                if (displayName != null && !displayName.isBlank()) {
                    meta.setDisplayName(Text.legacy(displayName));
                }

                List<String> lore = section.getStringList("lore");
                if (!lore.isEmpty()) {
                    meta.setLore(lore.stream().map(Text::legacy).toList());
                }

                ConfigurationSection enchantments = section.getConfigurationSection("enchantments");
                if (enchantments != null) {
                    for (Map.Entry<String, Object> enchantEntry : enchantments.getValues(false).entrySet()) {
                        String enchantKey = enchantEntry.getKey().toLowerCase(Locale.ROOT);
                        int level;
                        try {
                            level = Integer.parseInt(String.valueOf(enchantEntry.getValue()));
                        } catch (NumberFormatException ignored) {
                            continue;
                        }
                        Enchantment enchantment = Registry.ENCHANTMENT.get(
                                NamespacedKey.minecraft(enchantKey)
                        );
                        if (enchantment == null || level < 1) {
                            plugin.getLogger().warning("Неизвестное зачарование в loot.items."
                                    + key + ": " + enchantKey);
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
            }
            result.add(stack);
        }
        return result;
    }
}
