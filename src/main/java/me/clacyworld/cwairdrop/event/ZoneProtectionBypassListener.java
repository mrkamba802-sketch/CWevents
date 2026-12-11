package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.menu.LootMenuHolder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.entity.Firework;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;

/**
 * Снимает отмену действий от сторонних систем приватов внутри активных
 * зон аирдропов и разлома. Собственный запрет событий остаётся приоритетным:
 * здесь снимается только та отмена, которая не требуется логикой CW-AirDrop.
 *
 * Listener регистрируется последним на HIGHEST. Softdepend в plugin.yml
 * обеспечивает более раннюю загрузку распространённых плагинов защиты.
 */
public final class ZoneProtectionBypassListener implements Listener {

    private final Collection<AirDropManager> airdropManagers;
    private final RazlomManager razlomManager;

    public ZoneProtectionBypassListener(Collection<AirDropManager> airdropManagers,
                                         RazlomManager razlomManager) {
        this.airdropManagers = airdropManagers;
        this.razlomManager = razlomManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Location blockLocation = event.getBlock().getLocation();
        if (!isInEventZone(player, blockLocation)
                || isAirdropActionDenied(player, blockLocation)) {
            return;
        }

        // Разлом не запрещает ломать блоки. Внутри его зоны отмена от привата
        // (включая WorldGuard и защиту отдельных блоков) снимается.
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockDamage(BlockDamageEvent event) {
        if (isInEventZone(event.getPlayer(), event.getBlock().getLocation())) {
            event.setCancelled(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Location blockLocation = event.getBlockPlaced().getLocation();
        if (!isInEventZone(player, blockLocation)
                || isAirdropActionDenied(player, blockLocation)
                || isRiftActionDenied(player, blockLocation)) {
            return;
        }

        // Обычному игроку установка блоков запрещена самим ивентом.
        // Снять отмену можно только в случае, когда собственное правило
        // события не блокирует это действие (например, для bypass-права).
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();
        Location target = clicked == null ? null : clicked.getLocation();
        if (!isInEventZone(player, target)
                || isAirdropInteractionDenied(player, clicked, event.getItem())
                || isRiftInteractionDenied(player, event.getAction(), event.getItem())) {
            return;
        }

        // У некоторых приватов блокируется не весь Event, а только use result.
        event.setCancelled(false);
        if (clicked != null) {
            event.setUseInteractedBlock(Event.Result.ALLOW);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        Location inventoryLocation = event.getInventory().getLocation();
        if (!isInEventZone(player, inventoryLocation)
                || isAirdropInventoryDenied(player, event)) {
            return;
        }

        // В зоне разлома приваты сундуков/бочек и других блочных инвентарей
        // не должны мешать открытию. В аирдропе контейнеры по-прежнему запрещены.
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!isInEventZone(player, event.getRightClicked().getLocation())
                || isAirdropEntityInventoryDenied(player, event)) {
            return;
        }
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (isInEventZone(event.getPlayer(),
                event.getBlockClicked().getRelative(event.getBlockFace()).getLocation())) {
            event.setCancelled(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        if (event.getRemover() instanceof Player player
                && isInEventZone(player, event.getEntity().getLocation())
                && !isAirdropActionDenied(player, event.getEntity().getLocation())) {
            event.setCancelled(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && isAirdropActionDenied(event.getPlayer(), event.getFrom())
                || event.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && event.getTo() != null
                && isAirdropActionDenied(event.getPlayer(), event.getTo())) {
            // Эндэр-жемчуг остаётся запрещён собственными правилами аирдропа.
            return;
        }

        if (isInEventZone(event.getPlayer(), event.getFrom())
                || event.getTo() != null && isInEventZone(event.getPlayer(), event.getTo())) {
            event.setCancelled(false);
        }
    }

    private boolean isInEventZone(Player player, Location target) {
        if (player == null) {
            return false;
        }
        Location playerLocation = player.getLocation();
        if (isInsideAnyZone(playerLocation) || isInsideAnyZone(target)) {
            return true;
        }
        return false;
    }

    private boolean isInsideAnyZone(Location location) {
        if (location == null) {
            return false;
        }
        for (AirDropManager manager : airdropManagers) {
            if (manager.isInsideZone(location)) {
                return true;
            }
        }
        return razlomManager.isInsideQuarantine(location);
    }

    private boolean isAirdropActionDenied(Player player, Location target) {
        if (player == null) {
            return false;
        }
        Location playerLocation = player.getLocation();
        for (AirDropManager manager : airdropManagers) {
            if (manager.isProtectedPlayerAction(player, playerLocation)
                    || target != null && manager.isProtectedPlayerAction(player, target)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRiftActionDenied(Player player, Location target) {
        if (player == null) {
            return false;
        }
        return razlomManager.isProtectedPlayerAction(player, player.getLocation())
                || target != null && razlomManager.isProtectedPlayerAction(player, target);
    }

    private boolean isAirdropInteractionDenied(Player player, Block clicked, ItemStack item) {
        if (player == null || !isAirdropActionDenied(player,
                clicked == null ? null : clicked.getLocation())) {
            return false;
        }

        if (clicked != null) {
            if (clicked.getType() == Material.ENDER_CHEST
                    || clicked.getState() instanceof InventoryHolder
                    || clicked.getBlockData() instanceof Openable) {
                return true;
            }
        }

        if (item == null) {
            return false;
        }
        Material type = item.getType();
        return type == Material.FIREWORK_ROCKET
                || type == Material.FLINT_AND_STEEL
                || type == Material.FIRE_CHARGE
                || type == Material.END_CRYSTAL;
    }

    private boolean isRiftInteractionDenied(Player player, org.bukkit.event.block.Action action,
                                            ItemStack item) {
        if (player == null || item == null
                || (action != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                && action != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)
                || !razlomManager.isProtectedPlayerAction(player, player.getLocation())) {
            return false;
        }
        return item.getType() == Material.TRIDENT
                || item.getType() == Material.FIREWORK_ROCKET;
    }

    private boolean isAirdropInventoryDenied(Player player, InventoryOpenEvent event) {
        if (event.getInventory().getType() == InventoryType.CRAFTING
                || event.getInventory().getHolder() instanceof LootMenuHolder) {
            return false;
        }
        return isAirdropActionDenied(player, event.getInventory().getLocation());
    }

    private boolean isAirdropEntityInventoryDenied(Player player, PlayerInteractEntityEvent event) {
        return event.getRightClicked() instanceof InventoryHolder
                && isAirdropActionDenied(player, player.getLocation());
    }
}
