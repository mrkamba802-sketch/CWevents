package me.clacyworld.cwairdrop.manager;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

public final class AirDropManager {

    public static final String BYPASS_PERMISSION = "epicairdrop.bypass";
    public static final String ADMIN_PERMISSION = "cwairdrop.admin";

    private final JavaPlugin plugin;
    private final WorldGuardHook worldGuard;
    private final LootTable lootTable;
    private final Random random = new Random();
    private final BossBar bossBar = Bukkit.createBossBar("", BarColor.PURPLE, BarStyle.SEGMENTED_10);

    private BukkitTask tickerTask;
    private BukkitTask automaticTask;
    private AirDropSession active;

    public AirDropManager(JavaPlugin plugin, WorldGuardHook worldGuard) {
        this.plugin = plugin;
        this.worldGuard = worldGuard;
        this.lootTable = new LootTable(plugin);

        this.tickerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        scheduleAutomaticStarts();
    }

    private void scheduleAutomaticStarts() {
        if (!plugin.getConfig().getBoolean("auto.enabled", true)) {
            return;
        }

        long intervalMinutes = Math.max(1L,
                plugin.getConfig().getLong("auto.interval-minutes", 60L));
        long delaySeconds = Math.max(0L,
                plugin.getConfig().getLong("auto.start-delay-seconds", 3600L));
        long intervalTicks = intervalMinutes * 60L * 20L;
        long delayTicks = delaySeconds * 20L;

        automaticTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active == null) {
                startEvent(true);
            }
        }, delayTicks, intervalTicks);
    }

    public boolean startManual() {
        return startEvent(false);
    }

    private boolean startEvent(boolean automatic) {
        if (active != null) {
            if (!automatic) {
                broadcastSimple("messages.already-running");
            }
            return false;
        }

        Location landing = findSafeLocation();
        if (landing == null) {
            broadcastSimple("messages.start-failed");
            return false;
        }

        Block barrelBlock = landing.getBlock();
        BlockState originalState = barrelBlock.getState();
        org.bukkit.Chunk chunk = landing.getChunk();
        boolean wasForceLoaded = chunk.isForceLoaded();
        chunk.setForceLoaded(true);

        int captureSeconds = Math.max(1, plugin.getConfig().getInt("event.capture-seconds", 180));
        int height = Math.max(1, plugin.getConfig().getInt("spawn.drop-height", 40));
        Material crateMaterial = Material.matchMaterial(
                plugin.getConfig().getString("spawn.crate-material", "CRYING_OBSIDIAN")
        );
        if (crateMaterial == null || !crateMaterial.isBlock()) {
            crateMaterial = Material.CRYING_OBSIDIAN;
        }

        Location start = landing.clone().add(0.0, height, 0.0);
        ArmorStand crateStand = spawnCrateStand(start, crateMaterial);

        active = new AirDropSession(
                landing,
                originalState,
                chunk,
                wasForceLoaded,
                crateStand,
                captureSeconds,
                crateMaterial
        );

        String prefix = plugin.getConfig().getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = plugin.getConfig().getString("messages.start",
                "&fНад миром замечен таинственный груз! Координаты: &e%x%, %y%, %z%&f.");
        broadcastRaw(prefix + applyCoordinates(message, landing));
        refreshBossBar();

        plugin.getLogger().info((automatic ? "Автоматический" : "Ручной")
                + " аирдроп начат в " + landing.getWorld().getName()
                + " " + landing.getBlockX() + " " + landing.getBlockY() + " " + landing.getBlockZ());
        return true;
    }

    private Location findSafeLocation() {
        String configuredWorld = plugin.getConfig().getString("spawn.world", "world");
        World world = configuredWorld == null || configuredWorld.isBlank()
                ? null : Bukkit.getWorld(configuredWorld);
        if (world == null && !Bukkit.getWorlds().isEmpty()) {
            world = Bukkit.getWorlds().get(0);
        }
        if (world == null) {
            return null;
        }

        Location worldSpawn = world.getSpawnLocation();
        double centerX = plugin.getConfig().getDouble("spawn.center-x", worldSpawn.getX());
        double centerZ = plugin.getConfig().getDouble("spawn.center-z", worldSpawn.getZ());
        double radius = Math.max(1.0, plugin.getConfig().getDouble("spawn.search-radius", 5000.0));
        int attempts = Math.max(1, plugin.getConfig().getInt("spawn.max-attempts", 120));

        for (int attempt = 0; attempt < attempts; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = Math.sqrt(random.nextDouble()) * radius;
            int x = (int) Math.floor(centerX + Math.cos(angle) * distance);
            int z = (int) Math.floor(centerZ + Math.sin(angle) * distance);

            int highestY = world.getHighestBlockYAt(x, z);
            if (highestY <= world.getMinHeight() || highestY + 2 >= world.getMaxHeight()) {
                continue;
            }

            Block ground = world.getBlockAt(x, highestY, z);
            Block feet = world.getBlockAt(x, highestY + 1, z);
            Block head = world.getBlockAt(x, highestY + 2, z);
            Material groundType = ground.getType();

            if (!groundType.isSolid() || isUnsafeGround(groundType)) {
                continue;
            }
            if (!feet.getType().isAir() || !head.getType().isAir()) {
                continue;
            }

            Location candidate = new Location(world, x + 0.5, highestY + 1.0, z + 0.5);
            if (!world.getWorldBorder().isInside(candidate)) {
                continue;
            }
            if (worldGuard.isProtected(candidate) || worldGuard.isProtected(ground.getLocation())) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private boolean isUnsafeGround(Material material) {
        return switch (material) {
            case WATER, LAVA, CACTUS, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE,
                    SWEET_BERRY_BUSH, POWDER_SNOW, FIRE, SOUL_FIRE, WITHER_ROSE -> true;
            default -> false;
        };
    }

    private ArmorStand spawnCrateStand(Location location, Material crateMaterial) {
        ArmorStand stand = location.getWorld().spawn(location, ArmorStand.class);
        stand.setSmall(true);
        stand.setBasePlate(false);
        stand.setArms(false);
        stand.setGravity(false);
        stand.setMarker(true);
        stand.setInvulnerable(true);
        stand.setSilent(true);
        stand.setPersistent(false);
        stand.setCanPickupItems(false);
        EntityEquipment equipment = stand.getEquipment();
        if (equipment != null) {
            equipment.setHelmet(new ItemStack(crateMaterial));
        }
        return stand;
    }

    private void tick() {
        AirDropSession session = active;
        if (session == null) {
            return;
        }

        session.ageTicks++;

        switch (session.phase) {
            case DESCENT -> tickDescent(session);
            case CAPTURE -> tickCapture(session);
            case SELF_DESTRUCT -> tickSelfDestruct(session);
            case ASCENDING -> tickAscending(session);
            case LOOT -> {
                // Фонтан лута управляется отдельной задачей с интервалом в несколько тиков.
            }
        }

        if (active == session && session.ageTicks % 20 == 0) {
            refreshBossBar();
            if (session.phase != Phase.LOOT && session.phase != Phase.SELF_DESTRUCT
                    && session.phase != Phase.ASCENDING) {
                long lifetimeTicks = Math.max(60L,
                        plugin.getConfig().getLong("event.lifetime-seconds", 2700L)) * 20L;
                if (session.ageTicks >= lifetimeTicks) {
                    beginSelfDestruct(session);
                }
            }
        }
    }

    private void tickDescent(AirDropSession session) {
        session.descentTicks++;
        int durationTicks = Math.max(1, plugin.getConfig().getInt("spawn.descent-seconds", 30)) * 20;
        double progress = Math.min(1.0, session.descentTicks / (double) durationTicks);
        double startY = session.landing.getY()
                + Math.max(1, plugin.getConfig().getInt("spawn.drop-height", 40));
        double y = startY + (session.landing.getY() + 0.65 - startY) * progress;

        Location current = session.landing.clone().add(0.0, y - session.landing.getY(), 0.0);
        session.crateStand.teleport(current);
        session.world().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE,
                current, 2, 0.16, 0.18, 0.16, 0.005);
        session.world().spawnParticle(Particle.FLAME,
                current, 1, 0.12, 0.12, 0.12, 0.01);

        if (session.descentTicks >= durationTicks) {
            landCrate(session);
        }
    }

    private void landCrate(AirDropSession session) {
        session.phase = Phase.CAPTURE;
        session.landing.getBlock().setType(Material.BARREL, false);

        Location standLocation = session.landing.clone().add(0.0, 0.7, 0.0);
        session.crateStand.teleport(standLocation);

        Location titleLocation = session.landing.clone().add(0.5, 2.55, 0.5);
        Location timerLocation = session.landing.clone().add(0.5, 2.25, 0.5);
        session.hologramTitle = spawnHologramLine(titleLocation,
                plugin.getConfig().getString("hologram.title", "&c&lТАИНСТВЕННЫЙ ГРУЗ"));
        session.hologramTimer = spawnHologramLine(timerLocation,
                plugin.getConfig().getString("hologram.waiting", "&7Ожидание игроков рядом..."));

        session.world().playSound(session.landing, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.85f);
        session.world().spawnParticle(Particle.EXPLOSION,
                session.landing.clone().add(0.5, 0.3, 0.5), 1, 0.2, 0.2, 0.2, 0.0);

        broadcastSimple("messages.landed");
        updateHologram(session);
    }

    private ArmorStand spawnHologramLine(Location location, String text) {
        ArmorStand stand = location.getWorld().spawn(location, ArmorStand.class);
        stand.setInvisible(true);
        stand.setMarker(true);
        stand.setGravity(false);
        stand.setInvulnerable(true);
        stand.setSilent(true);
        stand.setPersistent(false);
        stand.setCustomName(Text.legacy(text));
        stand.setCustomNameVisible(true);
        return stand;
    }

    private void tickCapture(AirDropSession session) {
        session.ticksSinceLanding++;

        int lifetimeSeconds = Math.max(60, plugin.getConfig().getInt("event.lifetime-seconds", 2700));
        if (session.ageTicks >= lifetimeSeconds * 20L) {
            beginSelfDestruct(session);
            return;
        }

        int glowInterval = Math.max(1,
                plugin.getConfig().getInt("event.glow-interval-seconds", 5)) * 20;
        if (session.ticksSinceLanding % glowInterval == 0) {
            applyGlowing(session);
        }

        int miniInterval = Math.max(1,
                plugin.getConfig().getInt("event.mini-event-interval-seconds", 40)) * 20;
        if (session.ticksSinceLanding % miniInterval == 0) {
            runMiniEvent(session);
        }

        if (session.ticksSinceLanding % 20 == 0) {
            double playerRadius = Math.max(1.0,
                    plugin.getConfig().getDouble("protection.capture-player-radius", 10.0));
            boolean playerNearby = getPlayersInRadius(
                    session.landing, playerRadius, true
            ).stream().anyMatch(player -> player.getGameMode() == GameMode.SURVIVAL);

            if (playerNearby && session.captureRemaining > 0) {
                session.captureRemaining--;
            }
            updateHologram(session);

            if (session.captureRemaining <= 0) {
                beginLoot(session);
            }
        }
    }

    private void updateHologram(AirDropSession session) {
        if (session.hologramTimer == null || !session.hologramTimer.isValid()) {
            return;
        }

        double radius = Math.max(1.0,
                plugin.getConfig().getDouble("protection.capture-player-radius", 10.0));
        boolean playerNearby = getPlayersInRadius(session.landing, radius, true).stream()
                .anyMatch(player -> player.getGameMode() == GameMode.SURVIVAL);

        String text;
        if (!playerNearby) {
            text = plugin.getConfig().getString("hologram.waiting",
                    "&7Ожидание игроков рядом...");
        } else {
            text = plugin.getConfig().getString("hologram.countdown",
                    "&eДо открытия: &f%seconds% сек.");
            text = text.replace("%seconds%", Integer.toString(Math.max(0, session.captureRemaining)));
        }
        session.hologramTimer.setCustomName(Text.legacy(text));
    }

    private void applyGlowing(AirDropSession session) {
        double radius = Math.max(1.0,
                plugin.getConfig().getDouble("protection.glowing-radius", 15.0));
        int duration = Math.max(1,
                plugin.getConfig().getInt("event.glow-duration-seconds", 6)) * 20;

        for (Player player : getPlayersInRadius(session.landing, radius, false)) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.GLOWING, duration, 0, false, false, true
            ));
        }
    }

    private void runMiniEvent(AirDropSession session) {
        if (random.nextBoolean()) {
            runLightningMiniEvent(session);
        } else {
            spawnGuards(session);
        }
    }

    private void runLightningMiniEvent(AirDropSession session) {
        double radius = Math.max(1.0,
                plugin.getConfig().getDouble("protection.mini-event-radius", 8.0));
        List<Player> nearby = getPlayersInRadius(session.landing, radius, false);

        Location strikeLocation;
        Player chosenTarget = null;
        if (!nearby.isEmpty()) {
            chosenTarget = nearby.get(random.nextInt(nearby.size()));
            strikeLocation = chosenTarget.getLocation();
        } else {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = random.nextDouble() * radius;
            strikeLocation = session.landing.clone().add(
                    Math.cos(angle) * distance,
                    0.0,
                    Math.sin(angle) * distance
            );
        }

        session.world().strikeLightningEffect(strikeLocation);
        if (chosenTarget != null && chosenTarget.getLocation().distanceSquared(strikeLocation) <= 2.5 * 2.5) {
            chosenTarget.damage(4.0);
        }
    }

    private void spawnGuards(AirDropSession session) {
        for (int index = 0; index < 3; index++) {
            double angle = (Math.PI * 2.0 * index / 3.0) + random.nextDouble() * 0.35;
            double radius = 3.0 + random.nextDouble() * 2.0;
            int x = session.landing.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = session.landing.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = session.world().getHighestBlockYAt(x, z) + 1;
            Location spawn = new Location(session.world(), x + 0.5, y, z + 0.5);

            if (!spawn.getBlock().isPassable() || worldGuard.isProtected(spawn)) {
                continue;
            }

            Zombie zombie = session.world().spawn(spawn, Zombie.class);
            String guardName = plugin.getConfig().getString(
                    "mini-events.guard-name", "&cОхранник груза");
            zombie.setCustomName(Text.legacy(guardName));
            zombie.setCustomNameVisible(true);
            zombie.setCanPickupItems(false);
            zombie.setRemoveWhenFarAway(false);
            zombie.setPersistent(true);

            EntityEquipment equipment = zombie.getEquipment();
            if (equipment != null) {
                equipment.setHelmet(new ItemStack(Material.IRON_HELMET));
                equipment.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                equipment.setLeggings(new ItemStack(Material.IRON_LEGGINGS));
                equipment.setBoots(new ItemStack(Material.IRON_BOOTS));
                equipment.setDropChance(EquipmentSlot.HEAD, 0.0f);
                equipment.setDropChance(EquipmentSlot.CHEST, 0.0f);
                equipment.setDropChance(EquipmentSlot.LEGS, 0.0f);
                equipment.setDropChance(EquipmentSlot.FEET, 0.0f);
            }
            session.guards.add(zombie);
        }
    }

    private List<Player> getPlayersInRadius(Location center, double radius, boolean survivalOnly) {
        double radiusSquared = radius * radius;
        List<Player> players = new ArrayList<>();
        for (Entity entity : center.getWorld().getNearbyEntities(
                center, radius, radius, radius, candidate -> candidate instanceof Player)) {
            Player player = (Player) entity;
            if (player.getLocation().distanceSquared(center) <= radiusSquared
                    && (!survivalOnly || player.getGameMode() == GameMode.SURVIVAL)) {
                players.add(player);
            }
        }
        return players;
    }

    private void beginLoot(AirDropSession session) {
        if (active != session || session.phase != Phase.CAPTURE) {
            return;
        }

        session.phase = Phase.LOOT;
        session.landing.getWorld().playSound(
                session.landing, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.75f
        );
        session.landing.getWorld().spawnParticle(
                Particle.EXPLOSION_EMITTER, session.landing.clone().add(0.5, 1.0, 0.5),
                1, 0.25, 0.25, 0.25, 0.0
        );
        session.landing.getWorld().spawnParticle(
                Particle.TOTEM_OF_UNDYING, session.landing.clone().add(0.5, 1.0, 0.5),
                45, 0.65, 0.75, 0.65, 0.18
        );
        broadcastSimple("messages.opened");

        int minimumItems = Math.max(1,
                plugin.getConfig().getInt("loot.min-items-per-airdrop", 17));
        int maximumItems = Math.max(minimumItems,
                plugin.getConfig().getInt("loot.max-items-per-airdrop", 29));
        session.lootItems = lootTable.rollAirdropLoot(minimumItems, maximumItems);

        if (session.lootItems.isEmpty()) {
            plugin.getLogger().warning("Аирдроп открыт, но таблица loot.items не содержит активных предметов.");
            finish(session, true);
            return;
        }

        int fountainSeconds = Math.max(1,
                plugin.getConfig().getInt("event.loot-fountain-seconds", 5));
        int intervalTicks = Math.max(1,
                plugin.getConfig().getInt("event.loot-burst-interval-ticks", 5));
        int bursts = Math.max(1, (fountainSeconds * 20 + intervalTicks - 1) / intervalTicks);

        session.lootBursts = 0;
        session.lootItemIndex = 0;
        session.lootTotalBursts = bursts;
        session.lootTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.LOOT) {
                if (session.lootTask != null) {
                    session.lootTask.cancel();
                }
                return;
            }

            if (session.lootItemIndex >= session.lootItems.size()
                    || session.lootBursts >= session.lootTotalBursts) {
                session.lootTask.cancel();
                finish(session, true);
                return;
            }

            spawnLootBurst(session);
            session.lootBursts++;
            if (session.lootItemIndex >= session.lootItems.size()) {
                session.lootTask.cancel();
                finish(session, true);
            }
        }, 0L, intervalTicks);
    }

    /**
     * Равномерно распределяет заранее выбранные 17–29 наград по всей длительности фонтана.
     */
    private void spawnLootBurst(AirDropSession session) {
        Location origin = session.landing.clone().add(0.5, 1.15, 0.5);
        int remainingItems = session.lootItems.size() - session.lootItemIndex;
        int remainingBursts = Math.max(1, session.lootTotalBursts - session.lootBursts);
        int itemsThisBurst = Math.max(1,
                (int) Math.ceil(remainingItems / (double) remainingBursts));

        for (int index = 0; index < itemsThisBurst
                && session.lootItemIndex < session.lootItems.size(); index++) {
            ItemStack stack = session.lootItems.get(session.lootItemIndex++);
            Item item = session.world().dropItem(origin, stack);
            item.setPickupDelay(10);
            item.setVelocity(new Vector(
                    ThreadLocalRandom.current().nextDouble(-0.22, 0.22),
                    ThreadLocalRandom.current().nextDouble(0.32, 0.62),
                    ThreadLocalRandom.current().nextDouble(-0.22, 0.22)
            ));
        }

        session.world().spawnParticle(Particle.END_ROD, origin, 5, 0.2, 0.15, 0.2, 0.04);
        session.world().spawnParticle(Particle.FLAME, origin, 3, 0.15, 0.15, 0.15, 0.025);
    }

    private void beginSelfDestruct(AirDropSession session) {
        if (active != session || session.phase == Phase.SELF_DESTRUCT
                || session.phase == Phase.ASCENDING || session.phase == Phase.LOOT) {
            return;
        }

        session.phase = Phase.SELF_DESTRUCT;
        session.selfDestructTicks = 0;
        session.selfDestructRemaining = Math.max(1,
                plugin.getConfig().getInt("event.self-destruct-countdown-seconds", 10));
        broadcastWithToken("messages.timeout-start",
                "%seconds%", Integer.toString(session.selfDestructRemaining));
        updateSelfDestructHologram(session);
        refreshBossBar();
    }

    private void tickSelfDestruct(AirDropSession session) {
        session.selfDestructTicks++;
        if (session.selfDestructTicks % 20 != 0) {
            return;
        }

        session.selfDestructRemaining--;
        broadcastWithToken("messages.timeout-tick",
                "%seconds%", Integer.toString(Math.max(0, session.selfDestructRemaining)));
        updateSelfDestructHologram(session);

        if (session.selfDestructRemaining <= 0) {
            beginAscending(session);
        }
    }

    private void updateSelfDestructHologram(AirDropSession session) {
        if (session.hologramTimer != null && session.hologramTimer.isValid()) {
            String text = plugin.getConfig().getString("hologram.self-destruct",
                    "&cСамоуничтожение через &f%seconds% сек.!");
            session.hologramTimer.setCustomName(Text.legacy(
                    text.replace("%seconds%", Integer.toString(Math.max(0, session.selfDestructRemaining)))
            ));
        }
    }

    private void beginAscending(AirDropSession session) {
        session.phase = Phase.ASCENDING;
        session.ascentTicks = 0;

        Location origin = session.landing.clone().add(0.5, 0.8, 0.5);
        World world = session.world();
        for (int index = 0; index < 3; index++) {
            long delay = index * 8L;
            Bukkit.getScheduler().runTaskLater(plugin,
                    () -> {
                        if (active == session && session.phase == Phase.ASCENDING) {
                            world.strikeLightningEffect(origin);
                        }
                    }, delay);
        }

        Block barrel = session.landing.getBlock();
        if (barrel.getType() == Material.BARREL) {
            barrel.setType(Material.AIR, false);
        }

        FallingBlock movingBarrel = world.spawnFallingBlock(
                origin, Material.BARREL.createBlockData()
        );
        movingBarrel.setDropItem(false);
        movingBarrel.setHurtEntities(false);
        movingBarrel.setGravity(false);
        movingBarrel.setSilent(true);
        movingBarrel.setPersistent(false);
        session.movingBarrel = movingBarrel;
    }

    private void tickAscending(AirDropSession session) {
        session.ascentTicks++;
        int durationTicks = Math.max(1,
                plugin.getConfig().getInt("event.ascent-seconds", 3)) * 20;
        double progress = Math.min(1.0, session.ascentTicks / (double) durationTicks);
        double height = Math.max(1.0,
                plugin.getConfig().getDouble("event.ascent-height", 25.0));
        Location current = session.landing.clone().add(0.5, 0.8 + height * progress, 0.5);

        if (session.crateStand != null && session.crateStand.isValid()) {
            session.crateStand.teleport(current);
        }
        if (session.movingBarrel != null && session.movingBarrel.isValid()) {
            session.movingBarrel.teleport(current.clone().add(0.0, -0.5, 0.0));
        }

        session.world().spawnParticle(Particle.SOUL_FIRE_FLAME,
                current, 8, 0.24, 0.28, 0.24, 0.025);
        session.world().spawnParticle(Particle.DRAGON_BREATH,
                current, 5, 0.2, 0.25, 0.2, 0.015);

        if (session.ascentTicks >= durationTicks) {
            spawnFinalFirework(session, current);
            broadcastSimple("messages.timeout-finished");
            finish(session, false);
        }
    }

    private void spawnFinalFirework(AirDropSession session, Location location) {
        Firework firework = session.world().spawn(location, Firework.class);
        FireworkMeta meta = firework.getFireworkMeta();
        meta.setPower(1);
        meta.addEffect(FireworkEffect.builder()
                .with(FireworkEffect.Type.BALL_LARGE)
                .withColor(Color.RED, Color.PURPLE, Color.WHITE)
                .withFade(Color.PURPLE)
                .trail(true)
                .flicker(true)
                .build());
        firework.setFireworkMeta(meta);
        session.world().playSound(location, Sound.ENTITY_GENERIC_EXPLODE, 3.0f, 0.65f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (firework.isValid()) {
                firework.detonate();
            }
        }, 2L);
    }

    private void refreshBossBar() {
        AirDropSession session = active;
        if (session == null) {
            bossBar.removeAll();
            return;
        }

        String status = switch (session.phase) {
            case DESCENT -> plugin.getConfig().getString("bossbar.status.descent", "Падение груза");
            case CAPTURE -> plugin.getConfig().getString("bossbar.status.capture", "Захват");
            case LOOT -> plugin.getConfig().getString("bossbar.status.loot", "Фонтан лута");
            case SELF_DESTRUCT -> plugin.getConfig().getString("bossbar.status.self-destruct",
                    "Самоуничтожение: " + session.selfDestructRemaining + " сек.");
            case ASCENDING -> plugin.getConfig().getString("bossbar.status.ascending", "Вознесение");
        };

        long lifetimeSeconds = Math.max(1L,
                plugin.getConfig().getLong("event.lifetime-seconds", 2700L));
        long remaining = Math.max(0L, lifetimeSeconds - session.ageTicks / 20L);
        String time = session.phase == Phase.SELF_DESTRUCT
                ? session.selfDestructRemaining + " сек."
                : formatTime(remaining);

        String title = plugin.getConfig().getString("bossbar.title",
                "&cАирдроп &8| &f%status% &8| &eX: %x% Y: %y% Z: %z% &8| &f%time%");
        title = title.replace("%status%", status)
                .replace("%x%", Integer.toString(session.landing.getBlockX()))
                .replace("%y%", Integer.toString(session.landing.getBlockY()))
                .replace("%z%", Integer.toString(session.landing.getBlockZ()))
                .replace("%time%", time);

        bossBar.setTitle(Text.legacy(title));
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, remaining / (double) lifetimeSeconds)));

        List<Player> onlinePlayers = new ArrayList<>(Bukkit.getOnlinePlayers());
        for (Player player : onlinePlayers) {
            if (!bossBar.getPlayers().contains(player)) {
                bossBar.addPlayer(player);
            }
        }
        for (Player player : new ArrayList<>(bossBar.getPlayers())) {
            if (!player.isOnline()) {
                bossBar.removePlayer(player);
            }
        }
        bossBar.setVisible(true);
    }

    private String formatTime(long seconds) {
        long minutes = seconds / 60L;
        long remainder = seconds % 60L;
        return String.format(Locale.ROOT, "%02d:%02d", minutes, remainder);
    }

    public boolean isInsideZone(Location location) {
        AirDropSession session = active;
        if (session == null || location == null || location.getWorld() == null
                || !Objects.equals(location.getWorld(), session.landing.getWorld())) {
            return false;
        }
        double radius = Math.max(1.0, plugin.getConfig().getDouble("protection.radius", 30.0));
        return location.distanceSquared(session.landing) <= radius * radius;
    }

    public boolean isProtectedPlayerAction(Player player, Location location) {
        return player != null
                && !player.hasPermission(BYPASS_PERMISSION)
                && isInsideZone(location);
    }

    public boolean hasActiveEvent() {
        return active != null;
    }

    public LootTable getLootTable() {
        return lootTable;
    }

    public Location getDropLocation() {
        return active == null ? null : active.landing.clone();
    }

    public boolean teleportToDrop(Player player) {
        if (active == null || player == null) {
            return false;
        }
        Location destination = active.landing.clone().add(0.5, 2.0, 0.5);
        player.teleport(destination);
        return true;
    }

    public String getStatus() {
        if (active == null) {
            return plugin.getConfig().getString("bossbar.status.inactive", "неактивен");
        }
        return switch (active.phase) {
            case DESCENT -> plugin.getConfig().getString("bossbar.status.descent", "Падение груза");
            case CAPTURE -> plugin.getConfig().getString("bossbar.status.capture", "Захват");
            case LOOT -> plugin.getConfig().getString("bossbar.status.loot", "Фонтан лута");
            case SELF_DESTRUCT -> plugin.getConfig().getString("bossbar.status.self-destruct", "Самоуничтожение");
            case ASCENDING -> plugin.getConfig().getString("bossbar.status.ascending", "Вознесение");
        };
    }

    public void shutdown() {
        if (tickerTask != null) {
            tickerTask.cancel();
        }
        if (automaticTask != null) {
            automaticTask.cancel();
        }
        if (active != null) {
            cleanup(active);
            active = null;
        }
        bossBar.removeAll();
    }

    private void finish(AirDropSession session, boolean opened) {
        if (active != session) {
            return;
        }
        cleanup(session);
        active = null;
        if (opened) {
            broadcastSimple("messages.opened-finished");
        }
    }

    private void cleanup(AirDropSession session) {
        if (session.lootTask != null) {
            session.lootTask.cancel();
        }

        removeEntity(session.crateStand);
        removeEntity(session.hologramTitle);
        removeEntity(session.hologramTimer);
        removeEntity(session.movingBarrel);
        for (Zombie guard : session.guards) {
            removeEntity(guard);
        }

        Block barrel = session.landing.getBlock();
        if (barrel.getType() == Material.BARREL) {
            session.originalBlockState.update(true, false);
        }

        bossBar.removeAll();
        bossBar.setVisible(false);

        try {
            if (session.chunk.isForceLoaded() != session.wasForceLoaded) {
                session.chunk.setForceLoaded(session.wasForceLoaded);
            }
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Не удалось восстановить force-loaded состояние чанка: "
                    + exception.getMessage());
        }
    }

    private void removeEntity(Entity entity) {
        if (entity != null && entity.isValid()) {
            entity.remove();
        }
    }

    private void broadcastSimple(String path) {
        String prefix = plugin.getConfig().getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = plugin.getConfig().getString(path, "");
        broadcastRaw(prefix + message);
    }

    private void broadcastWithToken(String path, String token, String value) {
        String prefix = plugin.getConfig().getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = plugin.getConfig().getString(path, "").replace(token, value);
        broadcastRaw(prefix + message);
    }

    private void broadcastRaw(String message) {
        Bukkit.broadcast(Text.component(message));
    }

    private String applyCoordinates(String message, Location location) {
        return message.replace("%x%", Integer.toString(location.getBlockX()))
                .replace("%y%", Integer.toString(location.getBlockY()))
                .replace("%z%", Integer.toString(location.getBlockZ()));
    }

    public void sendStatus(org.bukkit.command.CommandSender sender) {
        if (active == null) {
            sender.sendMessage(Text.component(plugin.getConfig().getString(
                    "messages.status-inactive", "&7Сейчас нет активного аирдропа."
            )));
            return;
        }
        Location location = active.landing;
        String message = plugin.getConfig().getString(
                "messages.status-active",
                "&fАктивный груз: &e%x%, %y%, %z%&f. Стадия: &e%status%&f."
        );
        message = applyCoordinates(message, location).replace("%status%", getStatus());
        sender.sendMessage(Text.component(plugin.getConfig().getString("messages.prefix", "")
                + message));
    }

    private enum Phase {
        DESCENT,
        CAPTURE,
        LOOT,
        SELF_DESTRUCT,
        ASCENDING
    }

    private static final class AirDropSession {
        private final Location landing;
        private final BlockState originalBlockState;
        private final org.bukkit.Chunk chunk;
        private final boolean wasForceLoaded;
        private final ArmorStand crateStand;
        private final int captureDuration;
        private final Material crateMaterial;
        private final List<Zombie> guards = new ArrayList<>();

        private Phase phase = Phase.DESCENT;
        private ArmorStand hologramTitle;
        private ArmorStand hologramTimer;
        private FallingBlock movingBarrel;
        private BukkitTask lootTask;
        private List<ItemStack> lootItems = List.of();
        private int lootItemIndex;
        private int lootTotalBursts;
        private int ageTicks;
        private int descentTicks;
        private int ticksSinceLanding;
        private int captureRemaining;
        private int lootBursts;
        private int selfDestructTicks;
        private int selfDestructRemaining;
        private int ascentTicks;

        private AirDropSession(Location landing, BlockState originalBlockState,
                               org.bukkit.Chunk chunk, boolean wasForceLoaded,
                               ArmorStand crateStand, int captureDuration, Material crateMaterial) {
            this.landing = landing.clone();
            this.originalBlockState = originalBlockState;
            this.chunk = chunk;
            this.wasForceLoaded = wasForceLoaded;
            this.crateStand = crateStand;
            this.captureDuration = captureDuration;
            this.captureRemaining = captureDuration;
            this.crateMaterial = crateMaterial;
        }

        private World world() {
            return landing.getWorld();
        }
    }
}
