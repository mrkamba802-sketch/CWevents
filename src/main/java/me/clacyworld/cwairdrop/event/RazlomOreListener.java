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

        double ordinary = Math.max(0.0, manager.getConfig().getDouble("instability.ordinary-chance", 65.0));
        double gas = Math.max(0.0, manager.getConfig().getDouble("instability.gas-chance", 15.0));
        double micro = Math.max(0.0, manager.getConfig().getDouble("instability.micro-explosion-chance", 10.0));
        double jackpot = Math.max(0.0, manager.getConfig().getDouble("instability.jackpot-chance", 10.0));
        double total = ordinary + gas + micro + jackpot;
        if (total <= 0.0 || ordinary >= total) {
            return;
        }

        double roll = ThreadLocalRandom.current().nextDouble(total);
        if (roll < ordinary) {
            return;
        }
        roll -= ordinary;
        if (roll < gas) {
            triggerGas(player, blockLocation);
            return;
        }
        roll -= gas;
        if (roll < micro) {
            triggerMicroExplosion(player, blockLocation);
            return;
        }
        triggerJackpot(player, event, blockLocation, tool);
    }

    private boolean hasSilkTouch(ItemStack tool) {
        if (tool == null || tool.getType().isAir()) {
            return false;
        }
        return tool.getEnchantments().keySet().stream()
                .anyMatch(enchantment -> enchantment.getKey().getKey().equalsIgnoreCase("silk_touch"));
    }

    private void triggerGas(Player player, Location location) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Location center = location.clone().add(0.5, 0.5, 0.5);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, center,
                65, 0.45, 0.65, 0.45, 0.025);
        world.spawnParticle(Particle.SPORE_BLOSSOM_AIR, center,
                35, 0.55, 0.55, 0.55, 0.02);
        int duration = Math.max(1,
                manager.getConfig().getInt("instability.gas-duration-seconds", 4)) * 20;
        player.addPotionEffect(new PotionEffect(PotionEffectType.POISON,
                duration, 0, true, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                duration, 0, true, true, true));
    }

    private void triggerMicroExplosion(Player player, Location location) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Location center = location.clone().add(0.5, 0.5, 0.5);
        world.playSound(center, Sound.ENTITY_CREEPER_PRIMED, 1.0f, 0.85f);
        long delay = Math.max(1,
                manager.getConfig().getLong("instability.micro-explosion-delay-ticks", 30L));
        float power = (float) Math.max(0.1,
                manager.getConfig().getDouble("instability.micro-explosion-power", 2.0));
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (world.isChunkLoaded(center.getBlockX() >> 4, center.getBlockZ() >> 4)) {
                // Блоки не разрушаются, но взрыв наносит урон сущностям поблизости.
                world.createExplosion(center, power, false, false);
            }
        }, delay);
    }

    private void triggerJackpot(Player player, BlockBreakEvent event,
                                Location location, ItemStack tool) {
        event.setDropItems(false);
        int minimum = Math.max(2,
                manager.getConfig().getInt("instability.jackpot-multiplier-min", 2));
        int maximum = Math.max(minimum,
                manager.getConfig().getInt("instability.jackpot-multiplier-max", 3));
        int multiplier = ThreadLocalRandom.current().nextInt(minimum, maximum + 1);

        List<ItemStack> baseDrops = new ArrayList<>(event.getBlock().getDrops(tool, player));
        World world = location.getWorld();
        if (world != null) {
            Location dropLocation = location.clone().add(0.5, 0.5, 0.5);
            for (ItemStack drop : baseDrops) {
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

            // Необязательная дополнительная награда из независимой loot-таблицы разлома.
            boolean hasConfiguredBonus = manager.getLootTable().getKeys().stream()
                    .anyMatch(key -> manager.getLootTable().getChance(key) > 0.0);
            if (manager.getConfig().getBoolean("loot.jackpot-bonus-enabled", true)
                    && hasConfiguredBonus) {
                for (ItemStack bonus : manager.getLootTable().rollAirdropLoot(1, 1)) {
                    world.dropItemNaturally(dropLocation, bonus);
                }
            }

            Firework firework = world.spawn(dropLocation, Firework.class);
            FireworkMeta meta = firework.getFireworkMeta();
            meta.setPower(0);
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL_LARGE)
                    .withColor(Color.AQUA, Color.LIME, Color.WHITE)
                    .withFade(Color.YELLOW)
                    .trail(true)
                    .flicker(true)
                    .build());
            firework.setFireworkMeta(meta);
            world.playSound(dropLocation, Sound.ENTITY_PLAYER_LEVELUP, 1.4f, 1.1f);
            org.bukkit.Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (firework.isValid()) {
                    firework.detonate();
                }
            }, 1L);
        }
    }
}
