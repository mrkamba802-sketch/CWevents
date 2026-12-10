package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.menu.LootMenuHolder;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Trident;
import org.bukkit.entity.Player;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FireworkExplodeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class AirDropListener implements Listener {

    private final JavaPlugin plugin;
    private final AirDropManager manager;
    private final NamespacedKey guardDamageKey;
    private final NamespacedKey guardProjectileDamageKey;
    private final Set<Firework> monitoredFireworks = new HashSet<>();
    private BukkitTask fireworkMonitorTask;

    public AirDropListener(JavaPlugin plugin, AirDropManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.guardDamageKey = new NamespacedKey(plugin, "airdrop_guard_damage");
        this.guardProjectileDamageKey = new NamespacedKey(plugin, "airdrop_guard_projectile_damage");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGuardianProjectileLaunch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (!(projectile.getShooter() instanceof LivingEntity shooter)) {
            return;
        }

        Double damage = shooter.getPersistentDataContainer().get(
                guardDamageKey, PersistentDataType.DOUBLE);
        if (damage == null) {
            return;
        }

        // Легендарные утопленники не бросают трезубцы: их оружие остаётся во второй руке.
        if (shooter instanceof Drowned drowned && projectile instanceof Trident
                && drowned.getEquipment() != null
                && drowned.getEquipment().getItemInOffHand().getType() == Material.TRIDENT) {
            event.setCancelled(true);
            return;
        }

        projectile.getPersistentDataContainer().set(
                guardProjectileDamageKey, PersistentDataType.DOUBLE, damage);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGuardianDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }

        Double damage = null;
        if (event.getDamager() instanceof Projectile projectile) {
            damage = projectile.getPersistentDataContainer().get(
                    guardProjectileDamageKey, PersistentDataType.DOUBLE);
        }
        if (damage == null && event.getDamager() instanceof LivingEntity attacker) {
            damage = attacker.getPersistentDataContainer().get(
                    guardDamageKey, PersistentDataType.DOUBLE);
        }
        if (damage != null) {
            event.setDamage(Math.max(0.0, damage));
            if (event.getDamager() instanceof Drowned drowned
                    && drowned.getEquipment() != null
                    && drowned.getEquipment().getItemInOffHand().getType() == Material.TRIDENT) {
                drowned.swingOffHand();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (deny(event.getPlayer(), event.getBlock().getLocation(), "blocks",
                "&fВ радиусе &a[радиус] &fломать блоки запрещено.")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (deny(event.getPlayer(), event.getBlockPlaced().getLocation(), "blocks",
                "&fВ радиусе &a[радиус] &fставить блоки запрещено.")) {
            event.setCancelled(true);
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
        if (denyAtPlayerOrLocation(event.getPlayer(), destination, "liquids",
                "&fВ радиусе &a[радиус] &fразливать жидкости запрещено.")) {
            event.setCancelled(true);
        }
    }

    /**
     * Блокирует открытие блочных контейнеров, эндэр-сундуков,
     * рабочих станций с GUI, дверей, люков и запуск ограниченных предметов.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        boolean rightClick = event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;
        if (!rightClick) {
            return;
        }

        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();

        if (clicked != null) {
            Location blockLocation = clicked.getLocation();

            if (isContainerBlock(clicked)
                    && isDeniedAtPlayerOrLocation(player, blockLocation)) {
                event.setCancelled(true);
                sendRestrictionMessage(player, "containers",
                        "&fВ радиусе &a[радиус] &fоткрывать контейнеры запрещено.");
                return;
            }

            if (clicked.getBlockData() instanceof Openable
                    && isDeniedAtPlayerOrLocation(player, blockLocation)) {
                event.setCancelled(true);
                sendRestrictionMessage(player, "doors",
                        "&fВ радиусе &a[радиус] &fоткрывать двери и люки запрещено.");
                return;
            }
        }

        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }

        Material type = item.getType();
        if (type == Material.FIREWORK_ROCKET
                && isDeniedAtPlayerOrLocation(player,
                clicked == null ? null : clicked.getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(player, "fireworks",
                    "&fВ радиусе &a[радиус] &fфейерверки запрещены.");
            return;
        }

        boolean restrictedFireItem = type == Material.FLINT_AND_STEEL
                || type == Material.FIRE_CHARGE
                || type == Material.END_CRYSTAL;
        if (restrictedFireItem
                && isDeniedAtPlayerOrLocation(player,
                clicked == null ? null : clicked.getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(player, "fire",
                    "&fВ радиусе &a[радиус] &fиспользование огня и кристаллов запрещено.");
        }
    }

    private boolean isContainerBlock(Block block) {
        if (block.getType() == Material.ENDER_CHEST) {
            return true;
        }

        BlockState state = block.getState();
        return state instanceof InventoryHolder;
    }

    /**
     * Страховка для любых открываемых инвентарей, в том числе GUI рабочих блоков.
     * Меню редактирования лута плагина не затрагивается.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        // Личный инвентарь игрока (E) и его сетка крафта должны работать в зоне.
        if (event.getInventory().getType() == InventoryType.CRAFTING
                || event.getInventory().getHolder() instanceof LootMenuHolder) {
            return;
        }

        Location inventoryLocation = event.getInventory().getLocation();
        if (isDeniedAtPlayerOrLocation(player, inventoryLocation)) {
            event.setCancelled(true);
            sendRestrictionMessage(player, "containers",
                    "&fВ радиусе &a[радиус] &fоткрывать контейнеры запрещено.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        if (event.getRightClicked() instanceof InventoryHolder
                && manager.isProtectedPlayerAction(event.getPlayer(),
                event.getPlayer().getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(event.getPlayer(), "containers",
                    "&fВ радиусе &a[радиус] &fоткрывать контейнеры запрещено.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        if (player != null && deny(player, event.getBlock().getLocation(), "fire",
                "&fВ радиусе &a[радиус] &fразжигать огонь запрещено.")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        if (manager.isInsideZone(event.getToBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof EnderPearl pearl)
                || !(pearl.getShooter() instanceof Player player)) {
            return;
        }

        if (!manager.isProtectedPlayerAction(player, player.getLocation())) {
            return;
        }

        int before = count(player, Material.ENDER_PEARL);
        event.setCancelled(true);
        sendRestrictionMessage(player, "pearls",
                "&fВ радиусе &a[радиус] &fэндер-жемчуг запрещён.");
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            int after = count(player, Material.ENDER_PEARL);
            if (after < before) {
                giveOrDrop(player, new ItemStack(Material.ENDER_PEARL));
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPearlTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.ENDER_PEARL) {
            return;
        }

        Player player = event.getPlayer();
        boolean fromZone = manager.isInsideZone(event.getFrom());
        boolean toZone = event.getTo() != null && manager.isInsideZone(event.getTo());
        if (!player.hasPermission(AirDropManager.BYPASS_PERMISSION) && (fromZone || toZone)) {
            event.setCancelled(true);
            sendRestrictionMessage(player, "pearls",
                    "&fВ радиусе &a[радиус] &fтелепортация эндер-жемчугом запрещена.");
            giveOrDrop(player, new ItemStack(Material.ENDER_PEARL));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.CHORUS_FRUIT
                && manager.isProtectedPlayerAction(event.getPlayer(),
                event.getPlayer().getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(event.getPlayer(), "chorus",
                    "&fВ радиусе &a[радиус] &fплод хоруса запрещён.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(event.getPlayer(), "commands",
                    "&fВ радиусе &a[радиус] &fкоманды заблокированы.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrossbowFirework(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || !(event.getProjectile() instanceof Firework firework)) {
            return;
        }

        if (manager.isProtectedPlayerAction(player, player.getLocation())) {
            ItemStack refund = createFireworkItem(firework);
            int before = count(player, Material.FIREWORK_ROCKET);
            event.setCancelled(true);
            sendRestrictionMessage(player, "fireworks",
                    "&fВ радиусе &a[радиус] &fфейерверки запрещены.");
            refundIfConsumed(player, before, refund);
        }
    }

    /**
     * Не даём фейерверкам, запущенным снаружи, взорваться внутри зоны.
     * При удалении ракета возвращается исходному игроку с её метаданными.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRestrictedProjectileLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Firework firework)
                || !(firework.getShooter() instanceof Player player)
                || player.hasPermission(AirDropManager.BYPASS_PERMISSION)) {
            return;
        }

        if (manager.isProtectedPlayerAction(player, player.getLocation())) {
            ItemStack refund = createFireworkItem(firework);
            int before = count(player, Material.FIREWORK_ROCKET);
            event.setCancelled(true);
            sendRestrictionMessage(player, "fireworks",
                    "&fВ радиусе &a[радиус] &fфейерверки запрещены.");
            refundIfConsumed(player, before, refund);
            return;
        }

        if (manager.hasActiveEvent()) {
            monitorFirework(firework);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFireworkExplode(FireworkExplodeEvent event) {
        Firework firework = event.getEntity();
        if (!manager.isInsideZone(firework.getLocation())
                || !(firework.getShooter() instanceof Player player)
                || player.hasPermission(AirDropManager.BYPASS_PERMISSION)) {
            return;
        }

        ItemStack refund = createFireworkItem(firework);
        Location fallback = firework.getLocation().clone();
        event.setCancelled(true);
        firework.remove();
        monitoredFireworks.remove(firework);
        returnProjectileItem(player, refund, fallback);
        sendRestrictionMessage(player, "fireworks",
                "&fВ радиусе &a[радиус] &fфейерверки запрещены.");
    }

    private void monitorFirework(Firework firework) {
        monitoredFireworks.add(firework);
        if (fireworkMonitorTask == null) {
            fireworkMonitorTask = Bukkit.getScheduler().runTaskTimer(
                    plugin, this::tickMonitoredFireworks, 1L, 1L);
        }
    }

    private void tickMonitoredFireworks() {
        if (!manager.hasActiveEvent()) {
            monitoredFireworks.clear();
            fireworkMonitorTask.cancel();
            fireworkMonitorTask = null;
            return;
        }

        Iterator<Firework> iterator = monitoredFireworks.iterator();
        while (iterator.hasNext()) {
            Firework firework = iterator.next();
            if (firework == null || !firework.isValid() || firework.isDead()) {
                iterator.remove();
                continue;
            }

            if (!(firework.getShooter() instanceof Player player)
                    || player.hasPermission(AirDropManager.BYPASS_PERMISSION)) {
                iterator.remove();
                continue;
            }

            if (manager.isInsideZone(firework.getLocation())) {
                ItemStack refund = createFireworkItem(firework);
                Location fallback = firework.getLocation().clone();
                firework.remove();
                returnProjectileItem(player, refund, fallback);
                sendRestrictionMessage(player, "fireworks",
                        "&fВ радиусе &a[радиус] &fфейерверки запрещены.");
                iterator.remove();
            }
        }

        if (monitoredFireworks.isEmpty() && fireworkMonitorTask != null) {
            fireworkMonitorTask.cancel();
            fireworkMonitorTask = null;
        }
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

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlideToggle(EntityToggleGlideEvent event) {
        if (!(event.getEntity() instanceof Player player) || !event.isGliding()) {
            return;
        }

        if (manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            sendRestrictionMessage(player, "elytra",
                    "&fВ радиусе &a[радиус] &fэлитры запрещены.");
        }
    }

    /**
     * Игрок не сможет обойти запрет, уже летя на элитрах, а затем влетев в сферу.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMoveIntoProtectedZone(PlayerMoveEvent event) {
        if (event.getTo() == null) {
            return;
        }

        Player player = event.getPlayer();
        if (player.hasPermission(AirDropManager.BYPASS_PERMISSION)) {
            return;
        }

        boolean enteredZone = !manager.isInsideZone(event.getFrom())
                && manager.isInsideZone(event.getTo());
        if (!enteredZone) {
            return;
        }

        // Не оставляем открытым контейнер/рабочий интерфейс, открытый до входа в сферу.
        var openView = player.getOpenInventory();
        if (openView.getTopInventory().getType() != InventoryType.CRAFTING
                && !(openView.getTopInventory().getHolder() instanceof LootMenuHolder)) {
            player.closeInventory();
            sendRestrictionMessage(player, "containers",
                    "&fВ радиусе &a[радиус] &fоткрывать контейнеры запрещено.");
        }

        // Останавливаем элитру при пересечении границы, даже если игрок начал полёт снаружи.
        if (player.isGliding()) {
            player.setGliding(false);
            sendRestrictionMessage(player, "elytra",
                    "&fВ радиусе &a[радиус] &fэлитры запрещены.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        removeProtectedBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        removeProtectedBlocks(event.blockList());
    }

    private void removeProtectedBlocks(List<Block> blocks) {
        blocks.removeIf(block -> manager.isInsideZone(block.getLocation()));
    }

    private boolean deny(Player player, Location location, String messageKey, String fallback) {
        if (!isDeniedAtPlayerOrLocation(player, location)) {
            return false;
        }
        sendRestrictionMessage(player, messageKey, fallback);
        return true;
    }

    private boolean denyAtPlayerOrLocation(Player player, Location target,
                                           String messageKey, String fallback) {
        if (!isDeniedAtPlayerOrLocation(player, target)) {
            return false;
        }
        sendRestrictionMessage(player, messageKey, fallback);
        return true;
    }

    private boolean isDeniedAtPlayerOrLocation(Player player, Location target) {
        if (player == null || player.hasPermission(AirDropManager.BYPASS_PERMISSION)) {
            return false;
        }
        return manager.isInsideZone(player.getLocation())
                || (target != null && manager.isInsideZone(target));
    }

    private void sendRestrictionMessage(Player player, String messageKey, String fallback) {
        double radius = Math.max(1.0, manager.getConfig().getDouble("protection.radius", 100.0));
        DecimalFormat format = new DecimalFormat("0.##",
                DecimalFormatSymbols.getInstance(Locale.US));
        String radiusText = format.format(radius);

        String message = manager.getConfig().getString("protection.messages." + messageKey, fallback);
        message = message.replace("[радиус]", radiusText)
                .replace("%radius%", radiusText);
        player.sendMessage(Text.component(message));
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
}
