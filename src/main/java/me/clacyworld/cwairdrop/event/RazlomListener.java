package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.entity.FireworkExplodeEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public final class RazlomListener implements Listener {

    private final JavaPlugin plugin;
    private final RazlomManager manager;
    private final Set<Projectile> monitoredProjectiles = new HashSet<>();
    private BukkitTask projectileMonitorTask;

    public RazlomListener(JavaPlugin plugin, RazlomManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    /**
     * A joining player must receive the active rift boss bar even if they
     * spawn in another world or far away from the event coordinates.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        manager.addBossBarViewer(event.getPlayer());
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
     * Не позволяет воде или лаве, размещённой снаружи, затекать внутрь карантина
     * (и не даёт уже находящейся в зоне жидкости растекаться наружу).
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        if (manager.isInsideQuarantine(event.getBlock().getLocation())
                || manager.isInsideQuarantine(event.getToBlock().getLocation())) {
            event.setCancelled(true);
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
        Projectile projectile = event.getEntity();
        if (!(projectile.getShooter() instanceof Player player)
                || manager.hasQuarantineBypass(player)) {
            return;
        }

        ItemStack refund = createRestrictedProjectileItem(projectile);
        if (refund == null) {
            return;
        }

        String messageKey = projectile instanceof Trident ? "tridents" : "fireworks";
        String fallback = projectile instanceof Trident
                ? "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены."
                : "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.";

        if (manager.isProtectedPlayerAction(player, player.getLocation())) {
            int before = count(player, refund.getType());
            event.setCancelled(true);
            warn(player, messageKey, fallback);
            refundIfConsumed(player, before, refund);
            return;
        }

        // Снаряд отслеживается до попадания в карантин. При входе его действие
        // отменяется, а исходный предмет возвращается бросившему игроку.
        if (manager.hasActiveEvent()) {
            monitorProjectile(projectile);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Trident trident)
                || !(trident.getShooter() instanceof Player player)
                || manager.hasQuarantineBypass(player)) {
            return;
        }
        if (manager.isInsideQuarantine(trident.getLocation())
                || manager.isInsideQuarantine(event.getEntity().getLocation())) {
            ItemStack refund = trident.getItem().clone();
            Location fallback = trident.getLocation().clone();
            event.setCancelled(true);
            trident.remove();
            returnProjectileItem(player, refund, fallback);
            warn(player, "tridents",
                    "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFireworkExplode(FireworkExplodeEvent event) {
        Firework firework = event.getEntity();
        if (!manager.isInsideQuarantine(firework.getLocation())
                || !(firework.getShooter() instanceof Player player)
                || manager.hasQuarantineBypass(player)) {
            return;
        }

        ItemStack refund = createFireworkItem(firework);
        Location fallback = firework.getLocation().clone();
        event.setCancelled(true);
        firework.remove();
        monitoredProjectiles.remove(firework);
        returnProjectileItem(player, refund, fallback);
        warn(player, "fireworks",
                "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
    }

    private void monitorProjectile(Projectile projectile) {
        monitoredProjectiles.add(projectile);
        if (projectileMonitorTask == null) {
            projectileMonitorTask = Bukkit.getScheduler().runTaskTimer(
                    plugin, this::tickMonitoredProjectiles, 1L, 1L);
        }
    }

    private void tickMonitoredProjectiles() {
        if (!manager.hasActiveEvent()) {
            monitoredProjectiles.clear();
            projectileMonitorTask.cancel();
            projectileMonitorTask = null;
            return;
        }

        Iterator<Projectile> iterator = monitoredProjectiles.iterator();
        while (iterator.hasNext()) {
            Projectile projectile = iterator.next();
            if (projectile == null || !projectile.isValid() || projectile.isDead()) {
                iterator.remove();
                continue;
            }

            if (!(projectile.getShooter() instanceof Player player)
                    || manager.hasQuarantineBypass(player)) {
                iterator.remove();
                continue;
            }

            if (manager.isInsideQuarantine(projectile.getLocation())) {
                ItemStack refund = createRestrictedProjectileItem(projectile);
                Location fallback = projectile.getLocation().clone();
                projectile.remove();
                if (refund != null) {
                    returnProjectileItem(player, refund, fallback);
                    warn(player, projectile instanceof Trident ? "tridents" : "fireworks",
                            projectile instanceof Trident
                                    ? "&fВ радиусе &a(%radius% блоков) &fтрезубцы запрещены."
                                    : "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
                }
                iterator.remove();
            }
        }

        if (monitoredProjectiles.isEmpty() && projectileMonitorTask != null) {
            projectileMonitorTask.cancel();
            projectileMonitorTask = null;
        }
    }

    private ItemStack createRestrictedProjectileItem(Projectile projectile) {
        if (projectile instanceof Trident trident) {
            return trident.getItem().clone();
        }
        if (projectile instanceof Firework firework) {
            return createFireworkItem(firework);
        }
        return null;
    }

    private ItemStack createFireworkItem(Firework firework) {
        ItemStack item = new ItemStack(Material.FIREWORK_ROCKET);
        item.setItemMeta(firework.getFireworkMeta());
        return item;
    }

    private void refundIfConsumed(Player player, int before, ItemStack refund) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && count(player, refund.getType()) < before) {
                giveOrDrop(player, refund.clone());
            }
        });
    }

    private void returnProjectileItem(Player player, ItemStack item, Location fallback) {
        if (player.isOnline()) {
            giveOrDrop(player, item);
        } else if (fallback != null && fallback.getWorld() != null) {
            fallback.getWorld().dropItemNaturally(fallback, item);
        }
    }

    private int count(Player player, Material material) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack != null && stack.getType() == material) {
                count += stack.getAmount();
            }
        }
        return count;
    }

    private void giveOrDrop(Player player, ItemStack item) {
        var leftovers = player.getInventory().addItem(item);
        leftovers.values().forEach(leftover ->
                player.getWorld().dropItemNaturally(player.getLocation(), leftover));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrossbowFirework(EntityShootBowEvent event) {
        if (!(event.getProjectile() instanceof Firework firework)
                || !(event.getEntity() instanceof Player player)
                || !manager.isProtectedPlayerAction(player, player.getLocation())) {
            return;
        }

        ItemStack refund = createFireworkItem(firework);
        int before = count(player, Material.FIREWORK_ROCKET);
        event.setCancelled(true);
        warn(player, "fireworks",
                "&fВ радиусе &a(%radius% блоков) &fфейерверки запрещены.");
        refundIfConsumed(player, before, refund);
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
        String formattedMessage = message.contains("%prefix%")
                ? message.replace("%prefix%", prefix)
                : prefix + message;
        player.sendMessage(Text.component(formattedMessage));
        player.sendActionBar(Text.component(formattedMessage));
    }

}
