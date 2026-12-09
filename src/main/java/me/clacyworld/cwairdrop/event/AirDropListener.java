package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class AirDropListener implements Listener {

    private final JavaPlugin plugin;
    private final AirDropManager manager;

    public AirDropListener(JavaPlugin plugin, AirDropManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (deny(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (deny(event.getPlayer(), event.getBlockPlaced().getLocation())) {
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
        if (deny(event.getPlayer(), destination)
                || deny(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }

        Material type = item.getType();
        boolean rightClick = event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;
        if (!rightClick) {
            return;
        }

        boolean restrictedItem = type == Material.FLINT_AND_STEEL
                || type == Material.FIRE_CHARGE
                || type == Material.END_CRYSTAL;
        if (!restrictedItem) {
            return;
        }

        Location target = event.getClickedBlock() == null
                ? event.getPlayer().getLocation()
                : event.getClickedBlock().getRelative(event.getBlockFace()).getLocation();
        if (deny(event.getPlayer(), target)
                || deny(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        if (player != null && deny(player, event.getBlock().getLocation())) {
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
        if (!(event.getEntity() instanceof org.bukkit.entity.EnderPearl pearl)
                || !(pearl.getShooter() instanceof Player player)) {
            return;
        }

        if (!manager.isProtectedPlayerAction(player, player.getLocation())) {
            return;
        }

        int before = count(player, Material.ENDER_PEARL);
        event.setCancelled(true);
        warn(player);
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
            warn(player);
            giveOrDrop(player, new ItemStack(Material.ENDER_PEARL));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (event.getItem().getType() == Material.CHORUS_FRUIT
                && manager.isProtectedPlayerAction(event.getPlayer(),
                event.getPlayer().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer());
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

    private boolean deny(Player player, Location location) {
        if (!manager.isProtectedPlayerAction(player, location)) {
            return false;
        }
        warn(player);
        return true;
    }

    private void warn(Player player) {
        String message = plugin.getConfig().getString("protection.actionbar",
                "&cВ зоне аирдропа запрещены команды, перлы, хорусы и изменение блоков!");
        player.sendActionBar(Text.component(message));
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
