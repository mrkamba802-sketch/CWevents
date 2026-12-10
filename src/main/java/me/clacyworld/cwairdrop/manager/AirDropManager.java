package me.clacyworld.cwairdrop.manager;

import me.clacyworld.cwairdrop.CWAirDropPlugin;
import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import me.clacyworld.cwairdrop.util.WorldEventLocationFinder;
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
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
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

    private final CWAirDropPlugin plugin;
    private final WorldGuardHook worldGuard;
    private final LootTable lootTable;
    private final FileConfiguration config;
    private final String eventId;
    private final NamespacedKey guardDamageKey;
    private final Random random = new Random();
    private final BossBar bossBar;

    private BukkitTask tickerTask;
    private BukkitTask automaticTask;
    private BukkitTask locationSearchTask;
    private boolean starting;
    private AirDropSession active;

    public AirDropManager(CWAirDropPlugin plugin, WorldGuardHook worldGuard,
                          LootTable lootTable, FileConfiguration config, String eventId) {
        this.plugin = plugin;
        this.worldGuard = worldGuard;
        this.lootTable = lootTable;
        this.config = config;
        this.eventId = eventId;
        this.guardDamageKey = new NamespacedKey(plugin, "airdrop_guard_damage");
        this.bossBar = Bukkit.createBossBar(
                "", bossBarColorFor(eventId), BarStyle.SEGMENTED_10);

        this.tickerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private static BarColor bossBarColorFor(String eventId) {
        return switch (eventId) {
            case "airdrop2" -> BarColor.YELLOW; // ближайший стандартный цвет к оранжевому
            case "airdrop3" -> BarColor.PINK;   // светло-красный
            default -> BarColor.GREEN;          // салатовый
        };
    }

    public boolean startManual() {
        return startEvent(false);
    }

    public boolean startAutomatic() {
        return startEvent(true);
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public String getEventId() {
        return eventId;
    }

    public String getDisplayName() {
        return config.getString("event.display-name", "&aОбычный Аирдроп");
    }

    private boolean startEvent(boolean automatic) {
        if (active != null || starting) {
            if (!automatic) {
                broadcastSimple("messages.already-running");
            }
            return false;
        }
        if (plugin.isAirdropRestTime()) {
            if (!automatic) {
                broadcastSimple("messages.rest-hours");
            }
            return false;
        }

        World world = Bukkit.getWorld("world");
        if (world == null) {
            plugin.getLogger().severe("Мир 'world' не загружен. Аирдроп не будет запущен.");
            broadcastSimple("messages.start-failed");
            return false;
        }

        Location worldSpawn = world.getSpawnLocation();
        double centerX = config.getDouble("spawn.center-x", worldSpawn.getX());
        double centerZ = config.getDouble("spawn.center-z", worldSpawn.getZ());
        double radius = Math.max(1.0, config.getDouble("spawn.search-radius", 5000.0));
        int attempts = Math.max(100, config.getInt("spawn.max-attempts", 1200));
        WorldEventLocationFinder.Search search = WorldEventLocationFinder.createSearch(
                world, worldGuard, centerX, centerZ, radius, attempts);

        starting = true;
        locationSearchTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            // Если поиск пересёк границу ночного окна, не начинаем новый аирдроп.
            if (plugin.isAirdropRestTime()) {
                cancelLocationSearch();
                if (!automatic) {
                    broadcastSimple("messages.rest-hours");
                }
                return;
            }

            // Чанк кандидата сначала подготавливается асинхронно. Проверка поверхности
            // и WorldGuard выполняется после загрузки на основном потоке сервера.
            search.nextAsync(plugin, landing -> {
                if (!starting) {
                    return;
                }
                if (plugin.isAirdropRestTime()) {
                    cancelLocationSearch();
                    if (!automatic) {
                        broadcastSimple("messages.rest-hours");
                    }
                    return;
                }
                if (landing != null) {
                    cancelLocationSearch();
                    completeStart(landing, automatic);
                    return;
                }
                if (search.isFinished()) {
                    cancelLocationSearch();
                    broadcastSimple("messages.start-failed");
                }
            });
        }, 1L, 1L);
        return true;
    }

    private void cancelLocationSearch() {
        if (locationSearchTask != null) {
            locationSearchTask.cancel();
            locationSearchTask = null;
        }
        starting = false;
    }

    private void completeStart(Location landing, boolean automatic) {
        Block barrelBlock = landing.getBlock();
        BlockState originalState = barrelBlock.getState();
        org.bukkit.Chunk chunk = landing.getChunk();
        boolean wasForceLoaded = chunk.isForceLoaded();
        chunk.setForceLoaded(true);

        int captureSeconds = Math.max(1, config.getInt("event.capture-seconds", 180));
        int height = Math.max(1, config.getInt("spawn.drop-height", 40));
        Material crateMaterial = Material.matchMaterial(
                config.getString("spawn.crate-material", "CRYING_OBSIDIAN")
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

        String prefix = config.getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = config.getString("messages.start",
                "&fНачался &r%event-name%&f! Координаты: &e%x%, %y%, %z%&f.");
        message = applyCoordinates(message, landing)
                .replace("%event-name%", getDisplayName());
        broadcastRaw(prefix + message);
        refreshBossBar();

        plugin.getLogger().info((automatic ? "Автоматический" : "Ручной")
                + " аирдроп начат в " + landing.getWorld().getName()
                + " " + landing.getBlockX() + " " + landing.getBlockY() + " " + landing.getBlockZ());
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
            applyWeaknessAura(session);
            refreshBossBar();
            if (session.phase != Phase.LOOT && session.phase != Phase.SELF_DESTRUCT
                    && session.phase != Phase.ASCENDING) {
                long lifetimeTicks = Math.max(60L,
                        config.getLong("event.lifetime-seconds", 2700L)) * 20L;
                if (session.ageTicks >= lifetimeTicks) {
                    beginSelfDestruct(session);
                }
            }
        }
    }

    private void tickDescent(AirDropSession session) {
        session.descentTicks++;
        int durationTicks = Math.max(1, config.getInt("spawn.descent-seconds", 30)) * 20;
        double progress = Math.min(1.0, session.descentTicks / (double) durationTicks);
        double startY = session.landing.getY()
                + Math.max(1, config.getInt("spawn.drop-height", 40));
        double y = startY + (session.landing.getY() + 0.65 - startY) * progress;

        Location current = session.landing.clone().add(0.0, y - session.landing.getY(), 0.0);
        session.crateStand.teleport(current);
        if (session.descentTicks % 5 == 0) {
            session.world().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE,
                    current, 2, 0.16, 0.18, 0.16, 0.005);
            session.world().spawnParticle(Particle.FLAME,
                    current, 1, 0.12, 0.12, 0.12, 0.01);
        }

        if (session.descentTicks >= durationTicks) {
            landCrate(session);
        }
    }

    private void landCrate(AirDropSession session) {
        session.phase = Phase.CAPTURE;
        session.landing.getBlock().setType(Material.BARREL, false);

        Location standLocation = session.landing.clone().add(0.0, 0.7, 0.0);
        session.crateStand.teleport(standLocation);

        Location titleLocation = session.landing.clone().add(0.0, 2.55, 0.0);
        Location timerLocation = session.landing.clone().add(0.0, 2.25, 0.0);
        session.hologramTitle = spawnHologramLine(titleLocation,
                config.getString("hologram.title", "%event-name%")
                        .replace("%event-name%", getDisplayName()));
        session.hologramTimer = spawnHologramLine(timerLocation,
                config.getString("hologram.waiting", "&7Ожидание игроков рядом..."));

        session.world().playSound(session.landing, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.85f);
        session.world().spawnParticle(Particle.EXPLOSION,
                session.landing.clone().add(0.0, 0.3, 0.0), 1, 0.2, 0.2, 0.2, 0.0);

        broadcastSimple("messages.landed");
        updateHologram(session, session.capturePlayersNearby);
    }

    private TextDisplay spawnHologramLine(Location location, String text) {
        TextDisplay display = location.getWorld().spawn(location, TextDisplay.class);
        display.setBillboard(Display.Billboard.CENTER);
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        display.setDefaultBackground(false);
        display.setSeeThrough(true);
        display.setShadowed(true);
        display.setInvulnerable(true);
        display.setPersistent(false);
        display.setText(Text.legacy(text));
        return display;
    }

    private void tickCapture(AirDropSession session) {
        session.ticksSinceLanding++;

        int lifetimeSeconds = Math.max(60, config.getInt("event.lifetime-seconds", 2700));
        if (session.ageTicks >= lifetimeSeconds * 20L) {
            beginSelfDestruct(session);
            return;
        }

        int glowInterval = Math.max(1,
                config.getInt("event.glow-interval-seconds", 5)) * 20;
        if (session.ticksSinceLanding % glowInterval == 0) {
            applyGlowing(session);
        }

        int miniInterval = Math.max(1,
                config.getInt("event.mini-event-interval-seconds", 40)) * 20;
        if (session.ticksSinceLanding % miniInterval == 0) {
            runMiniEvent(session);
        }

        if (session.ticksSinceLanding % 20 == 0) {
            double playerRadius = Math.max(1.0,
                    config.getDouble("protection.capture-player-radius", 10.0));
            boolean playerNearby = getPlayersInRadius(
                    session.landing, playerRadius, true
            ).stream().anyMatch(player -> player.getGameMode() == GameMode.SURVIVAL);
            session.capturePlayersNearby = playerNearby;

            if (playerNearby && session.captureRemaining > 0) {
                session.captureRemaining--;
            }
            updateHologram(session, playerNearby);

            if (session.captureRemaining <= 0) {
                beginLoot(session);
            }
        }
    }

    private boolean hasCapturePlayers(AirDropSession session) {
        return session.capturePlayersNearby;
    }

    private void updateHologram(AirDropSession session, boolean playerNearby) {
        if (session.hologramTimer == null || !session.hologramTimer.isValid()) {
            return;
        }

        String text;
        if (!playerNearby) {
            text = config.getString("hologram.waiting",
                    "&7Ожидание игроков рядом...");
        } else {
            text = config.getString("hologram.countdown",
                    "&eДо открытия: &f%seconds% сек.");
            text = text.replace("%seconds%", Integer.toString(Math.max(0, session.captureRemaining)));
        }
        session.hologramTimer.setText(Text.legacy(text));
    }

    private void applyGlowing(AirDropSession session) {
        double radius = Math.max(1.0,
                config.getDouble("protection.glowing-radius", 15.0));
        int duration = Math.max(1,
                config.getInt("event.glow-duration-seconds", 6)) * 20;

        for (Player player : getPlayersInRadius(session.landing, radius, false)) {
            player.addPotionEffect(new PotionEffect(
                    PotionEffectType.GLOWING, duration, 0, false, false, true
            ));
        }
    }

    private void applyWeaknessAura(AirDropSession session) {
        double radius = Math.max(1.0, config.getDouble("protection.radius", 100.0));
        double chance = Math.max(0.0, Math.min(100.0,
                config.getDouble("protection.weakness-chance", 21.0)));
        int duration = Math.max(1,
                config.getInt("protection.weakness-duration-seconds", 6)) * 20;

        for (Player player : session.world().getPlayers()) {
            // Зона аирдропа — горизонтальный цилиндр: эффект действует на любой высоте.
            if (isInsideZone(player.getLocation())
                    && random.nextDouble(100.0) < chance) {
                // Weakness II: amplifier 1 (уровни эффектов начинаются с нуля).
                player.addPotionEffect(new PotionEffect(
                        PotionEffectType.WEAKNESS, duration, 1, false, true, true
                ), true);
            }
        }
    }

    private void runMiniEvent(AirDropSession session) {
        // Во время ночного окна активный груз не запускает новые мини-ивенты.
        if (plugin.isAirdropRestTime()) {
            return;
        }
        // Защитники появляются только одной волной; дальнейшие мини-события — молнии.
        if (session.guardWavesSpawned < 1) {
            spawnGuards(session);
        } else {
            runLightningMiniEvent(session);
        }
    }

    private void runLightningMiniEvent(AirDropSession session) {
        double radius = Math.max(1.0,
                config.getDouble("protection.mini-event-radius", 8.0));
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
        if (session.guardWavesSpawned >= 1) {
            return;
        }

        double health;
        double damage;
        switch (eventId) {
            case "airdrop2" -> {
                health = 40.0;
                damage = 9.0;
            }
            case "airdrop3" -> {
                health = 50.0;
                damage = 14.0;
            }
            default -> {
                health = 30.0;
                damage = 6.0;
            }
        }

        List<Location> spawnLocations = new ArrayList<>();
        for (int index = 0; index < 2; index++) {
            Location spawn = findGuardSpawn(session, index);
            if (spawn == null) {
                plugin.getLogger().warning("Не удалось найти обе безопасные точки для защитников аирдропа; волна пропущена.");
                return;
            }
            spawnLocations.add(spawn);
        }

        for (int index = 0; index < spawnLocations.size(); index++) {
            Location spawn = spawnLocations.get(index);
            LivingEntity guard;
            if ("airdrop2".equals(eventId)) {
                Skeleton skeleton = session.world().spawn(spawn, Skeleton.class);
                equipGuard(skeleton,
                        Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE,
                        Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS,
                        Material.DIAMOND_SWORD, null,
                        Enchantment.PROTECTION, Enchantment.SHARPNESS);
                guard = skeleton;
            } else if ("airdrop3".equals(eventId)) {
                Drowned drowned = session.world().spawn(spawn, Drowned.class);
                // Трезубец находится во второй руке: утопленник преследует цель
                // и атакует вблизи, не выбирая дальний бросок трезубца.
                equipGuard(drowned,
                        Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
                        Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS,
                        Material.AIR, Material.TRIDENT, null, null);
                guard = drowned;
            } else {
                Zombie zombie = session.world().spawn(spawn, Zombie.class);
                equipGuard(zombie,
                        Material.IRON_HELMET, Material.IRON_CHESTPLATE,
                        Material.IRON_LEGGINGS, Material.IRON_BOOTS,
                        Material.IRON_SWORD, null, null, null);
                guard = zombie;
            }

            String guardName = config.getString(
                    "mini-events.guard-name", "&cОхранник груза");
            guard.setCustomName(Text.legacy(guardName));
            guard.setCustomNameVisible(true);
            guard.setPersistent(true);
            if (guard instanceof Mob mob) {
                mob.setCanPickupItems(false);
                mob.setRemoveWhenFarAway(false);
            }

            configureGuardStats(guard, health, damage);
            session.guards.add(guard);
        }

        session.guardWavesSpawned++;
    }

    private Location findGuardSpawn(AirDropSession session, int guardIndex) {
        for (int attempt = 0; attempt < 30; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double radius;
            if ("airdrop3".equals(eventId)) {
                // Оба легендарных защитника появляются рядом, чтобы сразу вступить в ближний бой.
                radius = 2.2 + random.nextDouble() * 0.8;
            } else {
                radius = 3.0 + random.nextDouble() * 2.0;
            }

            int x = session.landing.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = session.landing.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = session.world().getHighestBlockYAt(x, z) + 1;
            Location spawn = new Location(session.world(), x + 0.5, y, z + 0.5);
            if (spawn.getBlock().isPassable()
                    && spawn.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()
                    && !worldGuard.isProtected(spawn)) {
                return spawn;
            }
        }
        return null;
    }

    private void equipGuard(LivingEntity guard,
                            Material helmet, Material chestplate,
                            Material leggings, Material boots,
                            Material mainHand, Material offHand,
                            Enchantment armorEnchantment, Enchantment weaponEnchantment) {
        EntityEquipment equipment = guard.getEquipment();
        if (equipment == null) {
            return;
        }

        equipment.setHelmet(createGuardItem(helmet, armorEnchantment));
        equipment.setChestplate(createGuardItem(chestplate, armorEnchantment));
        equipment.setLeggings(createGuardItem(leggings, armorEnchantment));
        equipment.setBoots(createGuardItem(boots, armorEnchantment));
        equipment.setItemInMainHand(createGuardItem(mainHand, weaponEnchantment));
        equipment.setItemInOffHand(offHand == null
                ? new ItemStack(Material.AIR) : new ItemStack(offHand));

        equipment.setDropChance(EquipmentSlot.HEAD, 0.0f);
        equipment.setDropChance(EquipmentSlot.CHEST, 0.0f);
        equipment.setDropChance(EquipmentSlot.LEGS, 0.0f);
        equipment.setDropChance(EquipmentSlot.FEET, 0.0f);
        equipment.setDropChance(EquipmentSlot.HAND, 0.0f);
        equipment.setDropChance(EquipmentSlot.OFF_HAND, 0.0f);
    }

    private ItemStack createGuardItem(Material material, Enchantment enchantment) {
        ItemStack item = new ItemStack(material);
        if (enchantment != null) {
            item.addUnsafeEnchantment(enchantment, 1);
        }
        return item;
    }

    private void configureGuardStats(LivingEntity guard, double health, double damage) {
        AttributeInstance maxHealth = guard.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(health);
        }
        guard.setHealth(health);

        AttributeInstance attackDamage = guard.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attackDamage != null) {
            attackDamage.setBaseValue(damage);
        }
        guard.getPersistentDataContainer().set(
                guardDamageKey, PersistentDataType.DOUBLE, damage);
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
                Particle.EXPLOSION_EMITTER, session.landing.clone().add(0.0, 1.0, 0.0),
                1, 0.25, 0.25, 0.25, 0.0
        );
        session.landing.getWorld().spawnParticle(
                Particle.TOTEM_OF_UNDYING, session.landing.clone().add(0.0, 1.0, 0.0),
                45, 0.65, 0.75, 0.65, 0.18
        );
        broadcastSimple("messages.opened");

        int minimumItems = Math.max(1,
                config.getInt("loot.min-items-per-airdrop", 6));
        int maximumItems = Math.max(minimumItems,
                config.getInt("loot.max-items-per-airdrop", 15));
        session.lootItems = lootTable.rollAirdropLoot(minimumItems, maximumItems);

        if (session.lootItems.isEmpty()) {
            plugin.getLogger().warning("Аирдроп открыт, но таблица loot.items не содержит активных предметов.");
            finish(session, true);
            return;
        }

        int fountainSeconds = Math.max(1,
                config.getInt("event.loot-fountain-seconds", 10));
        int intervalTicks = Math.max(1,
                config.getInt("event.loot-burst-interval-ticks", 5));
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

            if (session.lootBursts >= session.lootTotalBursts) {
                session.lootTask.cancel();
                scheduleLootFinish(session);
                return;
            }

            spawnLootBurst(session);
            session.lootBursts++;
            if (session.lootBursts >= session.lootTotalBursts) {
                session.lootTask.cancel();
                scheduleLootFinish(session);
            }
        }, intervalTicks, intervalTicks);
    }

    private void scheduleLootFinish(AirDropSession session) {
        if (active != session || session.lootFinishTask != null) {
            return;
        }
        int delaySeconds = Math.max(0,
                config.getInt("event.loot-finish-delay-seconds", 3));
        session.lootFinishTask = Bukkit.getScheduler().runTaskLater(
                plugin, () -> finish(session, true), delaySeconds * 20L
        );
    }

    /**
     * Равномерно распределяет выбранные 6–15 наград по всей длительности фонтана.
     */
    private void spawnLootBurst(AirDropSession session) {
        Location origin = session.landing.clone().add(0.0, 1.15, 0.0);
        // Распределяем предметы равномерно по всем интервалам, чтобы фонтан
        // действительно продолжался полные 10 секунд даже при небольшом числе стеков.
        int firstItem = (int) ((long) session.lootBursts * session.lootItems.size()
                / session.lootTotalBursts);
        int endItem = (int) ((long) (session.lootBursts + 1) * session.lootItems.size()
                / session.lootTotalBursts);

        for (int index = firstItem; index < endItem; index++) {
            ItemStack stack = session.lootItems.get(index);
            Item item = session.world().dropItem(origin, stack);
            item.setPickupDelay(10);
            // Каждая награда получает своё направление и случайную дальность до 10 блоков.
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2.0);
            double distance = ThreadLocalRandom.current().nextDouble(0.75, 10.0);
            double horizontalSpeed = distance / 17.0;
            item.setVelocity(new Vector(
                    Math.cos(angle) * horizontalSpeed,
                    0.42,
                    Math.sin(angle) * horizontalSpeed
            ));
        }
        session.lootItemIndex = endItem;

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
                config.getInt("event.self-destruct-countdown-seconds", 10));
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
            String text = config.getString("hologram.self-destruct",
                    "&cСамоуничтожение через &f%seconds% сек.!");
            session.hologramTimer.setText(Text.legacy(
                    text.replace("%seconds%", Integer.toString(Math.max(0, session.selfDestructRemaining)))
            ));
        }
    }

    private void beginAscending(AirDropSession session) {
        session.phase = Phase.ASCENDING;
        session.ascentTicks = 0;

        Location origin = session.landing.clone().add(0.0, 0.8, 0.0);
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
                config.getInt("event.ascent-seconds", 3)) * 20;
        double progress = Math.min(1.0, session.ascentTicks / (double) durationTicks);
        double height = Math.max(1.0,
                config.getDouble("event.ascent-height", 25.0));
        Location current = session.landing.clone().add(0.0, 0.8 + height * progress, 0.0);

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
            case DESCENT -> config.getString("bossbar.status.descent", "Падение груза");
            case CAPTURE -> hasCapturePlayers(session)
                    ? config.getString("bossbar.status.capture", "Захват")
                    : config.getString("bossbar.status.waiting", "Ожидание игроков");
            case LOOT -> config.getString("bossbar.status.loot", "Фонтан лута");
            case SELF_DESTRUCT -> config.getString("bossbar.status.self-destruct",
                    "Самоуничтожение: " + session.selfDestructRemaining + " сек.");
            case ASCENDING -> config.getString("bossbar.status.ascending", "Вознесение");
        };

        long lifetimeSeconds = Math.max(1L,
                config.getLong("event.lifetime-seconds", 2700L));
        long remaining = Math.max(0L, lifetimeSeconds - session.ageTicks / 20L);
        String time = session.phase == Phase.SELF_DESTRUCT
                ? session.selfDestructRemaining + " сек."
                : formatTime(remaining);

        String title = config.getString("bossbar.title",
                "&cАирдроп &8| &f%status% &8| &eX: %x% Y: %y% Z: %z% &8| &f%time%");
        title = title.replace("%event-name%", getDisplayName())
                .replace("%status%", status)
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
        double radius = Math.max(1.0, config.getDouble("protection.radius", 100.0));
        // Ограничения образуют вертикальный цилиндр: высота и глубина не влияют на радиус.
        double dx = location.getX() - session.landing.getX();
        double dz = location.getZ() - session.landing.getZ();
        return dx * dx + dz * dz <= radius * radius;
    }

    public boolean isProtectedPlayerAction(Player player, Location location) {
        return player != null
                && !player.hasPermission(BYPASS_PERMISSION)
                && isInsideZone(location);
    }

    public boolean hasActiveEvent() {
        return active != null || starting;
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
            return config.getString("bossbar.status.inactive", "неактивен");
        }
        return switch (active.phase) {
            case DESCENT -> config.getString("bossbar.status.descent", "Падение груза");
            case CAPTURE -> hasCapturePlayers(active)
                    ? config.getString("bossbar.status.capture", "Захват")
                    : config.getString("bossbar.status.waiting", "Ожидание игроков");
            case LOOT -> config.getString("bossbar.status.loot", "Фонтан лута");
            case SELF_DESTRUCT -> config.getString("bossbar.status.self-destruct", "Самоуничтожение");
            case ASCENDING -> config.getString("bossbar.status.ascending", "Вознесение");
        };
    }

    public void shutdown() {
        if (locationSearchTask != null) {
            locationSearchTask.cancel();
            locationSearchTask = null;
        }
        starting = false;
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
        if (session.lootFinishTask != null) {
            session.lootFinishTask.cancel();
        }

        removeEntity(session.crateStand);
        removeEntity(session.hologramTitle);
        removeEntity(session.hologramTimer);
        removeEntity(session.movingBarrel);
        for (LivingEntity guard : session.guards) {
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
        String prefix = config.getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = config.getString(path, "");
        message = message.replace("%event-name%", getDisplayName());
        broadcastRaw(prefix + message);
    }

    private void broadcastWithToken(String path, String token, String value) {
        String prefix = config.getString("messages.prefix", "&8[&cАирдроп&8] ");
        String message = config.getString(path, "")
                .replace(token, value)
                .replace("%event-name%", getDisplayName());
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
            String inactiveMessage = config.getString(
                    "messages.status-inactive", "&7%event-name% не активен."
            ).replace("%event-name%", getDisplayName());
            sender.sendMessage(Text.component(config.getString("messages.prefix", "")
                    + inactiveMessage));
            return;
        }
        Location location = active.landing;
        String message = config.getString(
                "messages.status-active",
                "&fАктивный груз: &e%x%, %y%, %z%&f. Стадия: &e%status%&f."
        );
        message = applyCoordinates(message, location)
                .replace("%status%", getStatus())
                .replace("%event-name%", getDisplayName());
        sender.sendMessage(Text.component(config.getString("messages.prefix", "")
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
        private final List<LivingEntity> guards = new ArrayList<>();
        private int guardWavesSpawned;

        private Phase phase = Phase.DESCENT;
        private TextDisplay hologramTitle;
        private TextDisplay hologramTimer;
        private FallingBlock movingBarrel;
        private BukkitTask lootTask;
        private BukkitTask lootFinishTask;
        private List<ItemStack> lootItems = List.of();
        private int lootItemIndex;
        private int lootTotalBursts;
        private int ageTicks;
        private int descentTicks;
        private int ticksSinceLanding;
        private int captureRemaining;
        private boolean capturePlayersNearby;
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
