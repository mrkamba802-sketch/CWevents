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
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

public final class RazlomListener implements Listener {

    private final JavaPlugin plugin;
    private final RazlomManager manager;

    public RazlomListener(JavaPlugin plugin, RazlomManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (manager.isProtectedPlayerAction(event.getPlayer(),
                event.getBlockPlaced().getLocation())) {
            event.setCancelled(true);
            warn(event.getPlayer());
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
            warn(event.getPlayer());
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
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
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
        if (item.getType() == Material.TRIDENT || item.getType() == Material.FIREWORK_ROCKET) {
            event.setCancelled(true);
            warn(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof Trident trident
                && trident.getShooter() instanceof Player player
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player);
            return;
        }

        // Фейерверк, запущенный рукой/арбалетом в карантинной зоне.
        if (event.getEntity() instanceof Firework firework
                && manager.isInsideQuarantine(firework.getLocation())) {
            event.setCancelled(true);
            if (firework.getShooter() instanceof Player player
                    && manager.isProtectedPlayerAction(player, player.getLocation())) {
                warn(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrossbowFirework(EntityShootBowEvent event) {
        if (event.getProjectile() instanceof Firework
                && event.getEntity() instanceof Player player
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlideToggle(EntityToggleGlideEvent event) {
        if (event.getEntity() instanceof Player player && event.isGliding()
                && manager.isProtectedPlayerAction(player, player.getLocation())) {
            event.setCancelled(true);
            warn(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMoveIntoQuarantine(PlayerMoveEvent event) {
        if (event.getTo() == null) {
            return;
        }
        Player player = event.getPlayer();
        boolean wasInside = manager.isProtectedPlayerAction(player, event.getFrom());
        boolean isInside = manager.isProtectedPlayerAction(player, event.getTo());

        if (!wasInside && isInside) {
            warn(player);
        }
        if (isInside && player.isGliding()) {
            player.setGliding(false);
            warn(player);
        }
    }

    private void warn(Player player) {
        double radius = Math.max(1.0, plugin.getConfig().getDouble("razlom.lifetime-seconds", 3600));
        radius = Math.max(1.0, plugin.getConfig().getDouble("protection.radius", 125.0));
        String chat = plugin.getConfig().getString("messages.prefix", "");
        // Сообщения и радиус берутся из razlom.yml через менеджер-конфигурацию.
        chat = chat + "";
        String configuredChat = plugin.getConfig().getString("messages.prefix", "");
        String message = managerMessage("quarantine.chat-message",
                "&fВ зоне разлома &a(%radius% блоков) &cзапрещены команды, блоки, трезубцы, элитры и фейерверки!");
        String actionbar = managerMessage("quarantine.actionbar-message",
                "&cРазлом: команды, строительство, трезубцы, элитры и фейерверки запрещены!");
        message = message.replace("%radius%", format(radius));
        player.sendMessage(Text.component(configuredChat + message));
        player.sendActionBar(Text.component(actionbar));
    }

    private String managerMessage(String path, String fallback) {
        return manager.getConfig().getString(path, fallback);
    }

    private String format(double value) {
        return String.format(Locale.US, value == Math.rint(value) ? "%.0f" : "%.##f", value);
    }
}
