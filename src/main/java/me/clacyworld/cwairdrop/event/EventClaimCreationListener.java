package me.clacyworld.cwairdrop.event;

import me.clacyworld.cwairdrop.manager.AirDropManager;
import me.clacyworld.cwairdrop.manager.RazlomManager;
import me.clacyworld.cwairdrop.util.ClaimProtectionHook;
import me.clacyworld.cwairdrop.util.Text;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Запрещает создавать новые приваты внутри активных зон событий.
 * Существующие регионы/claims не обходятся: защита установленных claim-плагинов
 * продолжает работать поверх ограничений аирдропа и разлома.
 */
public final class EventClaimCreationListener implements Listener {

    private static final String DEFAULT_DENIED_MESSAGE =
            "&cСоздавать новые приваты в зонах ивентов запрещено.";
    private static final Pattern PROTECTION_STONE_TYPE =
            Pattern.compile("(?im)^\\s*type\\s*=\\s*[\"']([^\"']+)[\"']");

    private final JavaPlugin plugin;
    private final Collection<AirDropManager> airdropManagers;
    private final RazlomManager razlomManager;
    private final ClaimProtectionHook claimProtection;
    private final Set<Material> protectionStoneMaterials = new HashSet<>();

    public EventClaimCreationListener(JavaPlugin plugin,
                                      Collection<AirDropManager> airdropManagers,
                                      RazlomManager razlomManager,
                                      ClaimProtectionHook claimProtection) {
        this.plugin = plugin;
        this.airdropManagers = airdropManagers;
        this.razlomManager = razlomManager;
        this.claimProtection = claimProtection;
        loadProtectionStoneMaterials();
    }

    // WeelsBlockPrivates handles private placement at HIGH and ignores cancelled events.
    // Cancel first so its RegionListener never creates a region for this placement.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPrivateBlockPlace(BlockPlaceEvent event) {
        if (!isInsideAnyEvent(event.getBlockPlaced().getLocation())) {
            return;
        }

        boolean protectionStone = protectionStoneMaterials.contains(
                event.getBlockPlaced().getType());
        boolean weelsPrivate = claimProtection.isWeelsPrivateBlock(event.getItemInHand());
        if (!protectionStone && !weelsPrivate) {
            return;
        }

        deny(event.getPlayer(), event, event.getBlockPlaced().getLocation());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onClaimToolUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }

        Player player = event.getPlayer();
        Location clicked = event.getClickedBlock().getLocation();
        if (!isInsideAnyEvent(player.getLocation()) && !isInsideAnyEvent(clicked)) {
            return;
        }
        Location deniedLocation = isInsideAnyEvent(clicked) ? clicked : player.getLocation();

        ItemStack item = event.getItem();
        if (item == null || !claimProtection.isClaimModificationTool(item.getType())) {
            return;
        }

        deny(player, event, deniedLocation);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onClaimCommand(PlayerCommandPreprocessEvent event) {
        if (!isInsideAnyEvent(event.getPlayer().getLocation())
                || !isClaimCreationCommand(event.getMessage())) {
            return;
        }

        deny(event.getPlayer(), event, event.getPlayer().getLocation());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPrivateSign(SignChangeEvent event) {
        if (!isInsideAnyEvent(event.getBlock().getLocation())) {
            return;
        }

        for (String line : event.getLines()) {
            String normalized = line == null ? "" : line.trim().toLowerCase(Locale.ROOT);
            if (normalized.equals("[private]") || normalized.equals("[more users]")
                    || normalized.equals("[everyone]") || normalized.equals("[redstone]")) {
                deny(event.getPlayer(), event, event.getBlock().getLocation());
                return;
            }
        }
    }

    private boolean isInsideAnyEvent(Location location) {
        if (location == null) {
            return false;
        }
        for (AirDropManager manager : airdropManagers) {
            if (manager.isInsideZone(location)) {
                return true;
            }
        }
        // Включает и фазу предвестников, чтобы приват нельзя было создать
        // в области, где уже объявлен будущий разлом.
        return razlomManager.isInsideEventZone(location);
    }

    private boolean isClaimCreationCommand(String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            return false;
        }

        String[] parts = rawCommand.trim().split("\\s+");
        if (parts.length == 0) {
            return false;
        }

        String root = normalizeCommand(parts[0]);
        String sub = parts.length > 1 ? normalizeCommand(parts[1]) : "";
        String nested = parts.length > 2 ? normalizeCommand(parts[2]) : "";

        // GriefPrevention и GriefDefender claim-creation commands.
        if (root.equals("claim") || root.equals("gpclaim")) {
            return true;
        }
        // LWC/Lockette/BlockLocker: lock/private commands create block-level
        // protection and must be disabled even for players with event bypass.
        if (Set.of("lock", "cprivate", "cpublic", "cdonation", "lockette",
                "lockettepro", "blocklocker").contains(root)) {
            return true;
        }

        return switch (root) {
            case "lands", "land", "l" ->
                    Set.of("claim", "claimauto", "claimall", "create", "createarea", "auto")
                            .contains(sub);
            case "res", "residence", "resadmin" ->
                    Set.of("create", "auto", "createarea").contains(sub);
            case "town", "t", "towny" ->
                    Set.of("claim", "new", "create").contains(sub)
                            || (sub.equals("claim") && nested.equals("outpost"));
            case "plot", "p" ->
                    Set.of("claim", "auto").contains(sub);
            case "f", "faction", "factions" ->
                    Set.of("claim", "autoclaim").contains(sub);
            case "is", "island", "bskyblock", "acidisland" ->
                    Set.of("create", "new", "start").contains(sub);
            case "rp", "redprotect" ->
                    Set.of("claim", "create", "define").contains(sub);
            case "ps", "protectionstones" ->
                    Set.of("claim", "create").contains(sub);
            case "rg", "region", "worldguard" ->
                    Set.of("define", "claim", "redefine").contains(sub);
            case "gd", "griefdefender" ->
                    sub.equals("claim") || (sub.equals("create") && nested.equals("claim"));
            case "huskhc", "huskhclaims", "hc" ->
                    Set.of("claim", "create").contains(sub);
            default -> false;
        };
    }

    private String normalizeCommand(String part) {
        String normalized = part.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        int namespaceSeparator = normalized.indexOf(':');
        if (namespaceSeparator >= 0 && namespaceSeparator + 1 < normalized.length()) {
            normalized = normalized.substring(namespaceSeparator + 1);
        }
        return normalized;
    }

    private void deny(Player player, org.bukkit.event.Cancellable event, Location location) {
        event.setCancelled(true);
        if (player != null) {
            player.sendMessage(Text.component(privateCreationDeniedMessage(location)));
        }
    }

    /**
     * Берёт текст запрета из файла именно того события, в зоне которого
     * игрок пытается создать приват. Для каждого события есть независимая настройка.
     */
    private String privateCreationDeniedMessage(Location location) {
        for (AirDropManager manager : airdropManagers) {
            if (manager.isInsideZone(location)) {
                return manager.getConfig().getString(
                                "messages.private-creation-denied", DEFAULT_DENIED_MESSAGE)
                        .replace("%prefix%", manager.getConfig().getString("messages.prefix", ""));
            }
        }

        if (razlomManager.isInsideEventZone(location)) {
            return razlomManager.getPrivateCreationDeniedMessage();
        }

        return DEFAULT_DENIED_MESSAGE;
    }

    private void loadProtectionStoneMaterials() {
        Path pluginsDirectory = getPluginsDirectory();
        if (pluginsDirectory == null) {
            return;
        }

        Path blocksDirectory = pluginsDirectory.resolve("ProtectionStones").resolve("blocks");
        if (Files.isDirectory(blocksDirectory)) {
            try (Stream<Path> files = Files.list(blocksDirectory)) {
                files.filter(path -> path.getFileName().toString()
                                .toLowerCase(Locale.ROOT).endsWith(".toml"))
                        .forEach(this::readProtectionStoneToml);
            } catch (IOException exception) {
                // A missing/unreadable optional config should not prevent plugin startup.
            }
        }

        // Compatibility with older ProtectionStones releases using config.yml.
        Path legacyConfig = pluginsDirectory.resolve("ProtectionStones").resolve("config.yml");
        if (Files.isRegularFile(legacyConfig)) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(legacyConfig.toFile());
            ConfigurationSection blocks = yaml.getConfigurationSection("Blocks");
            if (blocks != null) {
                for (String materialName : blocks.getKeys(false)) {
                    addMaterial(materialName);
                }
            }
        }
    }

    private Path getPluginsDirectory() {
        Path dataDirectory = plugin.getDataFolder().toPath();
        return dataDirectory.getParent();
    }

    private void readProtectionStoneToml(Path file) {
        try {
            String content = Files.readString(file);
            Matcher matcher = PROTECTION_STONE_TYPE.matcher(content);
            while (matcher.find()) {
                addMaterial(matcher.group(1));
            }
        } catch (IOException exception) {
            // Skip a single malformed optional block definition.
        }
    }

    private void addMaterial(String materialName) {
        if (materialName == null || materialName.isBlank()) {
            return;
        }

        String normalized = materialName.trim();
        Material material = Material.matchMaterial(normalized);
        if (material == null && normalized.regionMatches(true, 0, "minecraft:", 0, 10)) {
            material = Material.matchMaterial(normalized.substring(10));
        }
        if (material == null) {
            int separator = normalized.indexOf(':');
            if (separator > 0) {
                material = Material.matchMaterial(normalized.substring(0, separator));
            }
        }
        if (material != null && material.isBlock()) {
            protectionStoneMaterials.add(material);
        }
    }
}
