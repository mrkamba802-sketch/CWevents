package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public final class RazlomListener implements Listener {

    private final RazlomManager manager;

    public RazlomListener(JavaPlugin plugin, RazlomManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRiftSpiderAttack(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !manager.isRiftSpider(event.getDamager())) {
            return;
        }

        int duration = Math.max(1,
                manager.getConfig().getInt("rift.spiders.effect-duration-seconds", 6)) * 20;
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.POISON, duration, 1, true, true, true));
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.BLINDNESS, duration, 0, true, true, true));
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS, duration, 0, true, true, true));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer(), "commands",
                    "&fВ радиусе &a(%radius% блоков) &fкоманды запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())
                || manager.isProtectedPlayerAction(event.getPlayer(),
                event.getBlockPlaced().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer(), "blocks",
                    "&fВ радиусе &a(%radius% блоков) &fустановка блоков запрещена.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Material bucket = event.getBucket();
        if (bucket != Material.WATER_BUCKET && bucket != Material.LAVA_BUCKET) {
            return;
        }

        Location destination = event.getBlockClicked()
                .getRelative(event.getBlockFace()).getLocation();
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())
                || manager.isProtectedPlayerAction(event.getPlayer(), destination)) {
            event.setCancelled(true);
            warn(event.getPlayer(), "liquids",
                    "&fВ радиусе &a(%radius% блоков) &fразлив воды и лавы запрещён.");
        }
    }

    /**
     * Правая кнопка с трезубцем блокируется целиком: это не даёт обойти запрет
     * на бросок или активацию «Тягуна» через разные варианты управления.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRestrictedItemUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!manager.isProtectedPlayerAction(player, player.getLocation())) {
            return;
        }

        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }
        if (item.getType() == Material.TRIDENT) {
            event.setCancelled(true);
            warn(player, "tridents",
                    "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены.");
        } else if (item.getType() == Material.FIREWORK_ROCKET) {
            event.setCancelled(true);
            warn(player, "fireworks",
                    "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof Trident trident
                && trident.getShooter() instanceof Player player
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player, "tridents",
                    "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены.");
            return;
        }

        // Фейерверк, запущенный рукой/арбалетом в карантинной зоне.
        if (event.getEntity() instanceof Firework firework
                && firework.getShooter() instanceof Player player
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player, "fireworks",
                    "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrossbowFirework(EntityShootBowEvent event) {
        if (event.getProjectile() instanceof Firework
                && event.getEntity() instanceof Player player
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player, "fireworks",
                    "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlideToggle(EntityToggleGlideEvent event) {
        if (event.getEntity() instanceof Player player && event.isGliding()
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player, "elytra",
                    "&fВ радиусе &a(%radius% блоков) &fэлитры запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMoveIntoQuarantine(PlayerMoveEvent event) {
        if (event.getTo() == null) {
            return;
        }
        Player player = event.getPlayer();
        boolean isInside = manager.isProtectedPlayerAction(player, event.getTo());
        if (isInside && player.isGliding()) {
            player.setGliding(false);
            warn(player, "elytra",
                    "&fВ радиусе &a(%radius% блоков) &fэлитры запрещены.");
        }
    }

    private void warn(Player player, String messageKey, String fallback) {
        double radius = Math.max(1.0, manager.getConfig().getDouble("quarantine.radius", 125.0));
        String prefix = manager.getConfig().getString("messages.prefix", "");
        String message = manager.getConfig().getString(
                "quarantine.messages." + messageKey, fallback);
        String radiusText = new DecimalFormat("0.##",
                DecimalFormatSymbols.getInstance(Locale.US)).format(radius);
        message = message.replace("%radius%", radiusText);
        player.sendMessage(Text.component(prefix + message));
        player.sendActionBar(Text.component(message));
    }

}
