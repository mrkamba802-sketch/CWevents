package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.RazlomManager;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Silverfish;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class RazlomOreListener implements Listener {

    private final JavaPlugin plugin;
    private final RazlomManager manager;

    public RazlomOreListener(JavaPlugin plugin, RazlomManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUnstableOreBreak(BlockBreakEvent event) {
        Location blockLocation = event.getBlock().getLocation();
        if (!manager.consumeUnstableOre(blockLocation)) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (hasSilkTouch(tool)) {
            return;
        }

        List<OreOutcome> passedOutcomes = new ArrayList<>();
        addOutcomeIfPassed(passedOutcomes, OreOutcome.POISON,
                "instability.poison-chance", 19.0);
        addOutcomeIfPassed(passedOutcomes, OreOutcome.BLINDNESS,
                "instability.blindness-chance", 17.0);
        addOutcomeIfPassed(passedOutcomes, OreOutcome.TRIPLE_DROPS,
                "instability.triple-drop-chance", 24.0);
        addOutcomeIfPassed(passedOutcomes, OreOutcome.CREEPER_EXPLOSION,
                "instability.explosion-chance", 28.0);
        addOutcomeIfPassed(passedOutcomes, OreOutcome.SILVERFISH,
                "instability.silverfish-chance", 49.0);

        if (passedOutcomes.isEmpty()) {
            return;
        }

        // Каждый шанс проверяется отдельно. Если сработало несколько,
        // выбираем один результат случайно, чтобы эффекты не накладывались друг на друга.
        OreOutcome outcome = passedOutcomes.get(
                ThreadLocalRandom.current().nextInt(passedOutcomes.size()));
        switch (outcome) {
            case POISON -> applyOreEffect(player, PotionEffectType.POISON,
                    "instability.poison-duration-seconds", 8,
                    "instability.poison-amplifier", 3);
            case BLINDNESS -> applyOreEffect(player, PotionEffectType.BLINDNESS,
                    "instability.blindness-duration-seconds", 8,
                    "instability.blindness-amplifier", 1);
            case TRIPLE_DROPS -> multiplyOreDrops(event, player, tool, blockLocation, 3);
            case CREEPER_EXPLOSION -> triggerCreeperExplosion(blockLocation);
            case SILVERFISH -> spawnSilverfish(player, blockLocation);
        }
    }

    private void addOutcomeIfPassed(List<OreOutcome> outcomes, OreOutcome outcome,
                                    String configPath, double defaultChance) {
        double chance = Math.max(0.0, Math.min(100.0,
                manager.getConfig().getDouble(configPath, defaultChance)));
        if (ThreadLocalRandom.current().nextDouble(100.0) < chance) {
            outcomes.add(outcome);
        }
    }

    private void applyOreEffect(Player player, PotionEffectType type,
                                String durationPath, int defaultDuration,
                                String amplifierPath, int defaultAmplifier) {
        int duration = Math.max(1,
                manager.getConfig().getInt(durationPath, defaultDuration)) * 20;
        int amplifier = Math.max(0,
                manager.getConfig().getInt(amplifierPath, defaultAmplifier));
        player.addPotionEffect(new PotionEffect(type, duration, amplifier,
                true, true, true));
    }

    private void multiplyOreDrops(BlockBreakEvent event, Player player,
                                  ItemStack tool, Location location, int multiplier) {
        event.setDropItems(false);
        World world = location.getWorld();
        if (world == null) {
            return;
        }

        Location dropLocation = location.clone().add(0.5, 0.5, 0.5);
        for (ItemStack drop : event.getBlock().getDrops(tool, player)) {
            int remaining = drop.getAmount() * multiplier;
            int maxStack = Math.max(1, drop.getMaxStackSize());
            while (remaining > 0) {
                int amount = Math.min(maxStack, remaining);
                ItemStack stack = drop.clone();
                stack.setAmount(amount);
                world.dropItemNaturally(dropLocation, stack);
                remaining -= amount;
            }
        }
        world.playSound(dropLocation, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        world.spawnParticle(Particle.HAPPY_VILLAGER, dropLocation, 12, 0.25, 0.3, 0.25, 0.04);
    }

    private void triggerCreeperExplosion(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Location center = location.clone().add(0.5, 0.5, 0.5);
        world.playSound(center, Sound.ENTITY_CREEPER_PRIMED, 1.0f, 0.9f);
        long delay = Math.max(1L,
                manager.getConfig().getLong("instability.explosion-delay-ticks", 30L));
        float power = (float) Math.max(0.1,
                manager.getConfig().getDouble("instability.explosion-power", 3.0));
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (world.isChunkLoaded(center.getBlockX() >> 4, center.getBlockZ() >> 4)) {
                // По эффекту как у крипера, но без разрушения блоков и поджога.
                world.createExplosion(center, power, false, false);
            }
        }, delay);
    }

    private void spawnSilverfish(Player player, Location location) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Location spawn = location.clone().add(0.5, 0.1, 0.5);
        Silverfish silverfish = world.spawn(spawn, Silverfish.class);
        silverfish.setCustomName(org.bukkit.ChatColor.translateAlternateColorCodes('&',
                manager.getConfig().getString("instability.silverfish-name",
                        "&8Чешуйница разлома")));
        silverfish.setCustomNameVisible(true);
        silverfish.setTarget(player);
    }

    private boolean hasSilkTouch(ItemStack tool) {
        if (tool == null || tool.getType().isAir()) {
            return false;
        }
        return tool.getEnchantments().keySet().stream()
                .anyMatch(enchantment -> enchantment.getKey().getKey().equalsIgnoreCase("silk_touch"));
    }

    private enum OreOutcome {
        POISON,
        BLINDNESS,
        TRIPLE_DROPS,
        CREEPER_EXPLOSION,
        SILVERFISH
    }

}
