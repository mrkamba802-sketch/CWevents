package me.clacyworld.cwairdrop.manager;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import me.clacyworld.cwairdrop.util.WorldEventLocationFinder;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
import me.clacyworld.cwairdrop.util.ClaimProtectionHook;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Мировой ивент «Тектонический разлом».
 * Изменение блоков выполняется пакетами на основном потоке сервера.
 */
public final class RazlomManager {

    private static final int DEFAULT_SURFACE_CLEARANCE_BLOCKS = 2;

    private final JavaPlugin plugin;
    private final WorldGuardHook worldGuard;
    private final ClaimProtectionHook claimProtection;
    private final org.bukkit.configuration.file.FileConfiguration config;
    private final LootTable lootTable;

    private int surfaceClearanceBlocks() {
        return Math.max(1, Math.min(4,
                config.getInt("rift.surface-clearance-blocks", DEFAULT_SURFACE_CLEARANCE_BLOCKS)));
    }
    private final NamespacedKey riftSpiderKey;
    private final Random random = new Random();
    private final BossBar bossBar = Bukkit.createBossBar("", BarColor.BLUE, BarStyle.SOLID);
    private Session active;
    private BukkitTask startSearchTask;
    private boolean starting;
    private RiftStartSearch pendingStart;

    public RazlomManager(JavaPlugin plugin, WorldGuardHook worldGuard,
                         org.bukkit.configuration.file.FileConfiguration config,
                         LootTable lootTable, ClaimProtectionHook claimProtection) {
        this.plugin = plugin;
        this.worldGuard = worldGuard;
        this.config = config;
        this.lootTable = lootTable;
        this.claimProtection = claimProtection;
        this.riftSpiderKey = new NamespacedKey(plugin, "rift_spider");
        scheduleAutomaticStarts();
    }

    private void scheduleAutomaticStarts() {
        if (!config.getBoolean("enabled", true) || !config.getBoolean("auto.enabled", true)) {
            return;
        }
        long intervalHours = Math.max(1L, config.getLong("auto.interval-hours", 12L));
        long delaySeconds = Math.max(0L, config.getLong("auto.start-delay-seconds", intervalHours * 3600L));
        long intervalTicks = intervalHours * 3600L * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active == null) {
                startEvent(true);
            }
        }, delaySeconds * 20L, intervalTicks);
    }

    public boolean startManual() {
        return startEvent(false);
    }

    public String getPrivateCreationDeniedMessage() {
        return config.getString("messages.private-creation-denied",
                        "%prefix%&cВ зоне тектонического разлома запрещено создавать приваты!")
                .replace("%prefix%", config.getString("messages.prefix", ""));
    }

    private boolean startEvent(boolean automatic) {
        if (active != null || starting) {
            if (!automatic) {
                broadcast("messages.already-running", "");
            }
            return false;
        }
        if (!config.getBoolean("enabled", true)) {
            if (!automatic) {
                Bukkit.broadcast(Text.component(config.getString("messages.prefix", "")
                        + config.getString("messages.disabled",
                        "&cИвент «Тектонический разлом» отключён в razlom.yml.")));
            }
            return false;
        }

        World world = Bukkit.getWorld("world");
        if (world == null) {
            plugin.getLogger().severe("Мир 'world' не загружен. Разлом не будет запущен.");
            broadcast("messages.start-failed", "");
            return false;
        }

        Location spawn = world.getSpawnLocation();
        double radius = Math.max(1.0, config.getDouble("spawn.search-radius", 5000.0));
        int configuredAttempts = Math.max(100, config.getInt("spawn.max-attempts", 1600));
        int length = Math.max(10, Math.min(100, config.getInt("rift.length", 45)));
        int width = Math.max(1, Math.min(9, config.getInt("rift.width-max", 5)));
        int minimumY = Math.max(world.getMinHeight(), config.getInt("rift.minimum-y", -50));

        RiftStartSearch search = new RiftStartSearch(world, spawn.getX(), spawn.getZ(),
                radius, Math.max(100, configuredAttempts / 4), 20,
                length, width, minimumY);
        search.locationSearch = WorldEventLocationFinder.createSearch(
                world, worldGuard, spawn.getX(), spawn.getZ(),
                radius, search.attemptsPerCandidate);
        starting = true;
        pendingStart = search;
        startSearchTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> tickStartSearch(search, automatic), 1L, 1L);
        return true;
    }

    /**
     * Поиск эпицентра и проверка полосы разлома выполняются небольшими пакетами.
     * Это ограничивает число чтений чанков и проверок WorldGuard за один тик.
     */
    private void tickStartSearch(RiftStartSearch search, boolean automatic) {
        if (pendingStart != search || active != null) {
            cancelStartSearch();
            return;
        }

        if (search.validator == null) {
            // Only inspect one candidate column per tick to avoid synchronous chunk-read bursts.
            Location candidate = search.locationSearch.next(1);
            if (candidate == null) {
                if (search.locationSearch.isFinished()) {
                    advanceRiftCandidate(search);
                }
                return;
            }

            search.candidate = candidate;
            search.headings = createRiftHeadings(search.length);
            search.validator = new RiftFootprintValidator(
                    search.world, candidate, search.headings, search.width, search.minimumY,
                    surfaceClearanceBlocks());
            if (search.validator.isFinished() && !search.validator.isValid()) {
                advanceRiftCandidate(search);
            }
            return;
        }

        search.validator.advance(worldGuard, claimProtection, 16);
        if (!search.validator.isFinished()) {
            return;
        }
        if (search.validator.isValid()) {
            beginWarning(search.candidate, search.headings, automatic);
        } else {
            advanceRiftCandidate(search);
        }
    }

    private void advanceRiftCandidate(RiftStartSearch search) {
        search.candidatesTried++;
        if (search.candidatesTried >= search.maximumCandidates) {
            plugin.getLogger().warning("Не найдена безопасная полоса для разлома в мире world вне WorldGuard-регионов.");
            cancelStartSearch();
            broadcast("messages.start-failed", "");
            return;
        }
        search.candidate = null;
        search.headings = null;
        search.validator = null;
        search.locationSearch = WorldEventLocationFinder.createSearch(
                search.world, worldGuard, search.centerX, search.centerZ,
                search.radius, search.attemptsPerCandidate);
    }

    private void cancelStartSearch() {
        if (startSearchTask != null) {
            startSearchTask.cancel();
            startSearchTask = null;
        }
        starting = false;
        pendingStart = null;
    }

    private void beginWarning(Location center, List<Double> headings, boolean automatic) {
        cancelStartSearch();

        int warningSeconds = Math.max(1, config.getInt("precursor.warning-seconds", 120));
        Session session = new Session(center, warningSeconds, headings);
        active = session;

        String startMessage = config.getString("messages.start",
                "&cОбнаружена тектоническая активность! Эпицентр: &e%x%, %y%, %z%&c. Разлом откроется через &e%seconds% сек.");
        startMessage = coordinates(startMessage, center)
                .replace("%seconds%", Integer.toString(warningSeconds));
        broadcastRaw(config.getString("messages.prefix", "") + startMessage);
        plugin.getLogger().info((automatic ? "Автоматический" : "Ручной")
                + " разлом отмечен в world: " + center.getBlockX() + " "
                + center.getBlockY() + " " + center.getBlockZ());

        updateBossBar(session);
        session.warningTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> tickWarning(session), 20L, 20L);
    }

    private List<Double> createRiftHeadings(int length) {
        List<Double> headings = new ArrayList<>();
        double angle = random.nextDouble() * Math.PI * 2.0;
        double curve = (random.nextDouble() - 0.5) * 0.035;
        for (int step = 0; step < length; step++) {
            angle += curve + (random.nextDouble() - 0.5) * 0.025;
            headings.add(angle);
        }
        return List.copyOf(headings);
    }

    private void tickWarning(Session session) {
        if (active != session || session.phase != Phase.WARNING) {
            cancel(session.warningTask);
            return;
        }

        int elapsed = session.warningTotal - session.warningRemaining;
        int pulseInterval = Math.max(1, config.getInt("precursor.pulse-interval-seconds", 15));
        boolean pulseDue = elapsed > 0 && elapsed % pulseInterval == 0;
        int nauseaInterval = Math.max(1, config.getInt("precursor.nausea-interval-seconds", 40));
        boolean nauseaDue = elapsed > 0 && elapsed - session.lastNauseaPulse >= nauseaInterval;
        if (pulseDue || nauseaDue) {
            sendTectonicPulse(session, pulseDue, nauseaDue);
        }

        session.warningRemaining--;
        updateBossBar(session);
        if (session.warningRemaining <= 0) {
            cancel(session.warningTask);
            beginGeneration(session);
        }
    }

    private void sendTectonicPulse(Session session, boolean pulseDue, boolean nauseaDue) {
        double radius = Math.max(1.0, config.getDouble("precursor.effect-radius", 150.0));
        double radiusSquared = radius * radius;
        int nauseaDuration = Math.max(1,
                config.getInt("precursor.nausea-duration-seconds", 3)) * 20;
        double upwardVelocity = Math.max(0.0, config.getDouble("precursor.upward-velocity", 0.18));
        double shakeChance = Math.max(0.0, Math.min(1.0,
                config.getDouble("precursor.random-camera-shake-chance", 0.35)));

        if (nauseaDue) {
            session.lastNauseaPulse = session.warningTotal - session.warningRemaining;
        }

        for (Player player : session.center.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(session.center) > radiusSquared) {
                continue;
            }

            if (pulseDue) {
                player.playSound(player.getLocation(), Sound.ENTITY_WARDEN_DIG,
                        (float) config.getDouble("precursor.warden-sound-volume", 0.8), 0.72f);
                player.playSound(player.getLocation(), Sound.BLOCK_GRAVEL_BREAK,
                        (float) config.getDouble("precursor.gravel-sound-volume", 0.9), 0.85f);
                if (random.nextDouble() < shakeChance) {
                    Vector velocity = player.getVelocity();
                    velocity.setY(Math.max(velocity.getY(), 0.0) + upwardVelocity);
                    player.setVelocity(velocity);
                }
            }

            if (nauseaDue) {
                player.addPotionEffect(new PotionEffect(
                        PotionEffectType.NAUSEA, nauseaDuration, 0, true, false, true
                ));
            }
        }
    }

    private void beginGeneration(Session session) {
        if (active != session) {
            return;
        }
        session.phase = Phase.GENERATING;
        initializeRiftGeometry(session);
        updateBossBar(session);

        int blocksPerTick = Math.max(1,
                Math.min(20, config.getInt("rift.blocks-per-tick", 20)));
        double tickBudgetMillis = Math.max(0.5,
                Math.min(2.5, config.getDouble("rift.tick-budget-ms", 1.5)));
        long tickBudgetNanos = (long) (tickBudgetMillis * 1_000_000.0);
        session.generationTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.GENERATING) {
                cancel(session.generationTask);
                return;
            }

            // Геометрия, очередь позиций и подготовка чанков идут отдельными
            // пакетами, чтобы старт разлома не создавал пиковую нагрузку.
            if (!session.geometryReady) {
                buildRiftGeometryBatch(session, 1);
                if (session.geometryReady) {
                    initializeGenerationPreparation(session);
                }
                return;
            }

            if (!session.generationQueueReady) {
                prepareGenerationQueueBatch(session, 300);
                return;
            }

            if (session.chunkLoadFailed) {
                cancel(session.generationTask);
                finish(session);
                broadcast("messages.start-failed", "");
                return;
            }

            if (!session.chunksReady) {
                loadGenerationChunksBatch(session);
                return;
            }

            if (session.generationQueue.isEmpty()) {
                cancel(session.generationTask);
                finish(session);
                broadcast("messages.start-failed", "");
                return;
            }

            int processed = 0;
            long workStartedAt = System.nanoTime();
            while (processed < blocksPerTick
                    && session.generationIndex < session.generationQueue.size()
                    && (processed == 0 || System.nanoTime() - workStartedAt < tickBudgetNanos)) {
                BlockPos pos = session.generationQueue.get(session.generationIndex++);
                Block block = session.center.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                Material currentType = block.getType();
                if (currentType == Material.BEDROCK) {
                    processed++;
                    continue;
                }

                boolean surfaceClearance = session.surfaceClearancePositions.contains(pos);
                if (surfaceClearance) {
                    session.surfaceClearanceBlockData.putIfAbsent(pos, block.getBlockData().clone());
                }

                Material ore = null;
                if (!surfaceClearance && session.wallPositions.contains(pos)
                        && random.nextDouble() * 100.0 < session.oreWallChance) {
                    ore = random.nextDouble() * 100.0 < session.ancientDebrisChance
                            ? Material.ANCIENT_DEBRIS
                            : session.generationOres.get(random.nextInt(session.generationOres.size()));
                }

                if (ore != null && !currentType.isAir() && currentType.isSolid()) {
                    block.setType(ore, false);
                    session.unstableOres.add(block.getLocation());
                } else {
                    block.setType(Material.AIR, false);
                }
                processed++;
            }

            if (session.generationIndex >= session.generationQueue.size()) {
                cancel(session.generationTask);
                beginActive(session);
            }
        }, 1L, 1L);
    }

    private void initializeGenerationPreparation(Session session) {
        session.generationQueue = new ArrayList<>();
        session.generationLayerIterator = session.layers.descendingMap().values().iterator();
        session.currentGenerationLayer = null;
        session.currentGenerationLayerIndex = 0;
        session.generationQueueReady = false;

        session.oreWallChance = Math.max(0.0, Math.min(100.0,
                config.getDouble("rift.ore-wall-chance", 18.0)));
        session.ancientDebrisChance = Math.max(0.0, Math.min(100.0,
                config.getDouble("rift.ancient-debris-chance", 2.0)));
        List<Material> ores = new ArrayList<>();
        for (String materialName : config.getStringList("rift.ore-materials")) {
            Material material = Material.matchMaterial(materialName);
            if (material != null && material.isBlock()) {
                ores.add(material);
            }
        }
        if (ores.isEmpty()) {
            ores = List.of(Material.DEEPSLATE_DIAMOND_ORE,
                    Material.DEEPSLATE_EMERALD_ORE, Material.DEEPSLATE_GOLD_ORE,
                    Material.GILDED_BLACKSTONE);
        }
        session.generationOres = List.copyOf(ores);

        session.chunksToForceLoad = new ArrayList<>(session.affectedChunks);
        session.chunkLoadIndex = 0;
        session.chunksReady = false;
    }

    private void prepareGenerationQueueBatch(Session session, int positionsPerTick) {
        int remaining = Math.max(1, positionsPerTick);
        while (remaining > 0) {
            if (session.currentGenerationLayer == null
                    || session.currentGenerationLayerIndex >= session.currentGenerationLayer.size()) {
                if (!session.generationLayerIterator.hasNext()) {
                    session.generationQueueReady = true;
                    return;
                }
                session.currentGenerationLayer = session.generationLayerIterator.next();
                session.currentGenerationLayerIndex = 0;
                continue;
            }

            int count = Math.min(remaining,
                    session.currentGenerationLayer.size() - session.currentGenerationLayerIndex);
            int end = session.currentGenerationLayerIndex + count;
            session.generationQueue.addAll(
                    session.currentGenerationLayer.subList(session.currentGenerationLayerIndex, end));
            session.currentGenerationLayerIndex = end;
            remaining -= count;
        }

        if (session.currentGenerationLayer != null
                && session.currentGenerationLayerIndex >= session.currentGenerationLayer.size()
                && !session.generationLayerIterator.hasNext()) {
            session.generationQueueReady = true;
        }
    }

    /**
     * Paper загружает/генерирует чанк асинхронно и вызывает completion на основном
     * потоке. Запрашиваем только один чанк одновременно, чтобы не создавать очередь
     * тяжёлой генерации и не блокировать тик вызовом getChunkAt().
     */
    private void loadGenerationChunksBatch(Session session) {
        if (session.chunkLoadPending || session.chunkLoadFailed) {
            return;
        }
        if (session.chunkLoadIndex >= session.chunksToForceLoad.size()) {
            session.chunksReady = true;
            return;
        }

        ChunkPos pos = session.chunksToForceLoad.get(session.chunkLoadIndex++);
        session.chunkLoadPending = true;
        try {
            session.center.getWorld().getChunkAtAsync(
                    pos.x(), pos.z(), true, false
            ).whenComplete((chunk, error) -> {
                Runnable completion = () -> {
                    if (active != session || session.phase != Phase.GENERATING) {
                        return;
                    }
                    session.chunkLoadPending = false;
                    if (error != null || chunk == null) {
                        session.chunkLoadFailed = true;
                        plugin.getLogger().warning("Не удалось асинхронно загрузить чанк разлома "
                                + pos.x() + " " + pos.z() + ": "
                                + (error == null ? "unknown error" : error.getMessage()));
                        return;
                    }

                    boolean wasForceLoaded = chunk.isForceLoaded();
                    session.chunks.put(chunkKey(pos.x(), pos.z()),
                            new ChunkState(chunk, wasForceLoaded));
                    if (!wasForceLoaded) {
                        chunk.setForceLoaded(true);
                    }
                    if (session.chunkLoadIndex >= session.chunksToForceLoad.size()) {
                        session.chunksReady = true;
                    }
                };

                if (Bukkit.isPrimaryThread()) {
                    completion.run();
                } else {
                    Bukkit.getScheduler().runTask(plugin, completion);
                }
            });
        } catch (RuntimeException exception) {
            session.chunkLoadPending = false;
            session.chunkLoadFailed = true;
            plugin.getLogger().warning("Не удалось запросить чанк разлома "
                    + pos.x() + " " + pos.z() + ": " + exception.getMessage());
        }
    }

    private long chunkKey(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private void initializeRiftGeometry(Session session) {
        World world = session.center.getWorld();
        int widthMin = Math.max(1, config.getInt("rift.width-min", 3));
        int widthMax = Math.max(widthMin, config.getInt("rift.width-max", 5));
        session.geometryTopWidth = widthMin + random.nextInt(widthMax - widthMin + 1);
        session.geometryBottomWidth = Math.max(1, session.geometryTopWidth - 2);
        session.geometryMinimumY = Math.max(world.getMinHeight(),
                config.getInt("rift.minimum-y", -50));
        session.geometryStep = 0;
        session.geometryReady = false;
        session.layers.clear();
        session.wallPositions.clear();
        session.geometryPositions.clear();
        session.surfaceClearancePositions.clear();
        session.surfaceClearanceBlockData.clear();
        session.affectedChunks.clear();
        session.riftSurfaceHeights.clear();
    }

    /**
     * Формирует геометрию по фактической высоте каждой колонки входа.
     * Дополнительный просвет удаляет снег и растительность над поверхностью,
     * которые не учитываются обычной картой высот Minecraft.
     */
    private void buildRiftGeometryBatch(Session session, int stepsPerTick) {
        World world = session.center.getWorld();
        int length = session.riftHeadings.size();
        int endStep = Math.min(length, session.geometryStep + Math.max(1, stepsPerTick));
        double centerX = session.center.getX();
        double centerZ = session.center.getZ();
        int surfaceClearance = surfaceClearanceBlocks();

        for (int step = session.geometryStep; step < endStep; step++) {
            double angle = session.riftHeadings.get(step);
            int x = (int) Math.round(centerX + Math.cos(angle) * step);
            int z = (int) Math.round(centerZ + Math.sin(angle) * step);
            int centerSurfaceY = world.getHighestBlockYAt(x, z);
            session.riftSurfaceHeights.add(centerSurfaceY);
            if (centerSurfaceY <= session.geometryMinimumY) {
                continue;
            }

            double perpendicularX = -Math.sin(angle);
            double perpendicularZ = Math.cos(angle);
            for (int index = 0; index < session.geometryTopWidth; index++) {
                double offset = index - (session.geometryTopWidth - 1) / 2.0;
                int blockX = x + (int) Math.round(perpendicularX * offset);
                int blockZ = z + (int) Math.round(perpendicularZ * offset);
                int columnSurfaceY = world.getHighestBlockYAt(blockX, blockZ);
                if (columnSurfaceY <= session.geometryMinimumY) {
                    continue;
                }

                int height = Math.max(1, columnSurfaceY - session.geometryMinimumY);
                int topY = Math.min(world.getMaxHeight() - 1,
                        columnSurfaceY + surfaceClearance);
                for (int y = session.geometryMinimumY; y <= topY; y++) {
                    double depthRatio = (columnSurfaceY - y) / (double) height;
                    int width = (int) Math.round(session.geometryTopWidth
                            - (session.geometryTopWidth - session.geometryBottomWidth) * depthRatio);
                    width = Math.max(1, Math.min(session.geometryTopWidth, width));
                    int firstLane = (session.geometryTopWidth - width) / 2;
                    if (index < firstLane || index >= firstLane + width) {
                        continue;
                    }

                    BlockPos pos = new BlockPos(blockX, y, blockZ);
                    if (session.geometryPositions.add(pos)) {
                        session.layers.computeIfAbsent(y, ignored -> new ArrayList<>()).add(pos);
                    }
                    session.affectedChunks.add(new ChunkPos(blockX >> 4, blockZ >> 4));
                    if (index == firstLane || index == firstLane + width - 1
                            || y == session.geometryMinimumY) {
                        session.wallPositions.add(pos);
                    }
                    if (y > columnSurfaceY) {
                        session.surfaceClearancePositions.add(pos);
                    }
                }
            }
        }

        session.geometryStep = endStep;
        if (endStep < length) {
            return;
        }

        session.geometryReady = true;
    }

    private void spawnRiftSpiders(Session session) {
        int minimumSpiders = Math.max(1, config.getInt("rift.spiders.min-count", 2));
        int maximumSpiders = Math.max(minimumSpiders,
                config.getInt("rift.spiders.max-count", 5));
        int requested = random.nextInt(minimumSpiders, maximumSpiders + 1);
        double spiderHealth = Math.max(1.0,
                config.getDouble("rift.spiders.health", 40.0));
        double spiderDamage = Math.max(0.0,
                config.getDouble("rift.spiders.attack-damage", 4.0));
        String displayName = config.getString(
                "rift.spiders.name", "&8&lОбитатели разлома");

        int attemptsPerSpider = Math.max(40, session.riftHeadings.size() * 2);
        SpiderSpawnSearch search = new SpiderSpawnSearch(
                requested, requested * attemptsPerSpider,
                spiderHealth, spiderDamage, displayName);
        session.spiderSpawnTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.ACTIVE) {
                cancel(session.spiderSpawnTask);
                session.spiderSpawnTask = null;
                return;
            }

            // Проверяем только одну площадку за тик: чтение поверхности,
            // проверка свободного пространства и запросы WorldGuard распределены.
            int checks = 0;
            while (checks < 1 && search.attempts < search.maximumAttempts
                    && search.safeSpawns.size() < search.requested) {
                search.attempts++;
                Location safeSpawn = findSafeSpiderSpawn(session, search.safeSpawns);
                if (safeSpawn != null) {
                    search.safeSpawns.add(safeSpawn);
                }
                checks++;
            }

            if (search.safeSpawns.size() >= search.requested
                    || search.attempts >= search.maximumAttempts) {
                cancel(session.spiderSpawnTask);
                session.spiderSpawnTask = null;
                spawnRiftSpiderEntities(session, search);
            }
        }, 1L, 1L);
    }

    private void spawnRiftSpiderEntities(Session session, SpiderSpawnSearch search) {
        World world = session.center.getWorld();
        for (Location spawn : search.safeSpawns) {
            Spider spider = world.spawn(spawn, Spider.class);
            spider.setCustomName(Text.legacy(search.displayName));
            spider.setCustomNameVisible(true);
            spider.setPersistent(true);
            spider.setRemoveWhenFarAway(false);
            spider.setAware(true);
            double followRange = Math.max(1.0,
                    config.getDouble("rift.spiders.follow-range", 30.0));
            AttributeInstance followRangeAttribute = spider.getAttribute(Attribute.FOLLOW_RANGE);
            if (followRangeAttribute != null) {
                followRangeAttribute.setBaseValue(followRange);
            }
            AttributeInstance maxHealth = spider.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                maxHealth.setBaseValue(search.spiderHealth);
            }
            spider.setHealth(search.spiderHealth);
            AttributeInstance attackDamage = spider.getAttribute(Attribute.ATTACK_DAMAGE);
            if (attackDamage != null) {
                attackDamage.setBaseValue(search.spiderDamage);
            }
            spider.getPersistentDataContainer().set(
                    riftSpiderKey, PersistentDataType.BYTE, (byte) 1);
            session.riftSpiders.add(spider);
        }

        if (search.safeSpawns.size() < search.requested) {
            plugin.getLogger().warning("В разломе удалось разместить только "
                    + search.safeSpawns.size() + " из " + search.requested
                    + " пауков: не хватило безопасных площадок.");
        }
    }

    /**
     * Ищет точку на поверхности, а не внутри блока: проверяет безопасный пол,
     * свободное место по высоте и сторонам, границы мира и WorldGuard.
     */
    private Location findSafeSpiderSpawn(Session session, List<Location> reserved) {
        World world = session.center.getWorld();
        if (session.riftHeadings.isEmpty()
                || session.riftSurfaceHeights.size() != session.riftHeadings.size()) {
            return null;
        }

        int step = random.nextInt(session.riftHeadings.size());
        double angle = session.riftHeadings.get(step);
        double side = random.nextBoolean() ? 1.0 : -1.0;
        double offset = session.geometryTopWidth / 2.0 + 1.5;
        double perpendicularX = -Math.sin(angle) * offset * side;
        double perpendicularZ = Math.cos(angle) * offset * side;
        int x = (int) Math.round(session.center.getX()
                + Math.cos(angle) * step + perpendicularX);
        int z = (int) Math.round(session.center.getZ()
                + Math.sin(angle) * step + perpendicularZ);
        // Центральная линия разлома уже вырезана — высоту ищем по его внешней кромке.
        int groundY = world.getHighestBlockYAt(x, z);
        int feetY = groundY + 1;
        if (groundY <= world.getMinHeight() || feetY + 2 >= world.getMaxHeight()) {
            return null;
        }

        Material ground = world.getBlockAt(x, groundY, z).getType();
        if (!isSafeSpiderGround(ground)) {
            return null;
        }

        Location spawn = new Location(world, x + 0.5, feetY, z + 0.5);
        if (!world.getWorldBorder().isInside(spawn)
                || !hasSpiderClearance(world, x, feetY, z)
                || worldGuard.isProtected(spawn)
                || worldGuard.isProtected(new Location(world, x + 0.5, groundY, z + 0.5))) {
            return null;
        }

        boolean tooClose = reserved.stream()
                .anyMatch(existing -> existing.distanceSquared(spawn) < 9.0);
        return tooClose ? null : spawn;
    }

    private boolean hasSpiderClearance(World world, int x, int feetY, int z) {
        if (!world.getBlockAt(x, feetY, z).isPassable()
                || !world.getBlockAt(x, feetY + 1, z).isPassable()) {
            return false;
        }

        // Паук шире одного блока: оставляем свободное место по четырём сторонам.
        int[][] neighbours = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] offset : neighbours) {
            if (!world.getBlockAt(x + offset[0], feetY, z + offset[1]).isPassable()
                    || !world.getBlockAt(x + offset[0], feetY + 1, z + offset[1]).isPassable()) {
                return false;
            }
        }
        return true;
    }

    private boolean isSafeSpiderGround(Material material) {
        if (!material.isSolid() || material.name().endsWith("_LEAVES")) {
            return false;
        }
        return switch (material) {
            case WATER, LAVA, CACTUS, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE,
                    SWEET_BERRY_BUSH, POWDER_SNOW, FIRE, SOUL_FIRE, WITHER_ROSE -> false;
            default -> true;
        };
    }

    private void beginActive(Session session) {
        if (active != session) {
            return;
        }
        session.phase = Phase.ACTIVE;
        session.activeRemaining = (int) Math.min(Integer.MAX_VALUE,
                Math.max(60L, config.getLong("lifetime-seconds", 3000L)));
        spawnRiftSpiders(session);
        broadcast("messages.opened", "");
        updateBossBar(session);
        session.activeTask = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> tickActive(session), 20L, 20L);
    }

    private void tickActive(Session session) {
        if (active != session || session.phase != Phase.ACTIVE) {
            cancel(session.activeTask);
            return;
        }
        session.activeRemaining--;
        int warning = Math.max(1, config.getInt("collapse.warning-seconds", 60));
        if (!session.collapseWarned && session.activeRemaining <= warning) {
            session.collapseWarned = true;
            String message = config.getString("collapse.warning-message",
                    "&cРазлом начинает схлопываться! Выбирайтесь на поверхность!");
            broadcastRaw(config.getString("messages.prefix", "") + message);
        }
        updateBossBar(session);
        if (session.activeRemaining <= 0) {
            cancel(session.activeTask);
            beginCollapse(session);
        }
    }

    private void beginCollapse(Session session) {
        if (active != session) {
            return;
        }
        session.phase = Phase.COLLAPSING;
        session.collapseTicks = 0;
        session.collapseTotalTicks = Math.max(20,
                config.getInt("collapse.duration-seconds", 15) * 20);
        session.collapseQueue = new ArrayList<>();
        session.collapseLayerIterator = session.layers.values().iterator();
        session.currentCollapseLayer = null;
        session.currentCollapseLayerIndex = 0;
        session.collapseQueueReady = false;
        session.collapseBlockIndex = 0;
        updateBossBar(session);

        int blocksPerTick = Math.max(1,
                Math.min(20, config.getInt("collapse.blocks-per-tick", 20)));
        double tickBudgetMillis = Math.max(0.5,
                Math.min(2.5, config.getDouble("collapse.tick-budget-ms", 1.5)));
        long tickBudgetNanos = (long) (tickBudgetMillis * 1_000_000.0);
        session.collapseTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.COLLAPSING) {
                cancel(session.collapseTask);
                return;
            }

            if (!session.collapseQueueReady) {
                buildCollapseQueueBatch(session, 300);
                if (!session.collapseQueueReady) {
                    return;
                }
            }

            session.collapseTicks++;
            int processed = 0;
            long workStartedAt = System.nanoTime();
            while (processed < blocksPerTick
                    && session.collapseBlockIndex < session.collapseQueue.size()
                    && (processed == 0 || System.nanoTime() - workStartedAt < tickBudgetNanos)) {
                BlockPos pos = session.collapseQueue.get(session.collapseBlockIndex++);
                Block block = session.center.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                BlockData originalSurfaceData = session.surfaceClearanceBlockData.remove(pos);
                if (originalSurfaceData != null) {
                    block.setBlockData(originalSurfaceData, false);
                } else if (block.getType() != Material.BEDROCK) {
                    block.setType(pos.y() < 0 ? Material.DEEPSLATE : Material.STONE, false);
                }
                session.unstableOres.remove(block.getLocation());
                processed++;
            }

            if (session.collapseTicks % 20 == 0
                    || session.collapseBlockIndex >= session.collapseQueue.size()) {
                updateBossBar(session);
            }
            if (session.collapseBlockIndex >= session.collapseQueue.size()) {
                cancel(session.collapseTask);
                finish(session);
            }
        }, 1L, 1L);
    }

    private void buildCollapseQueueBatch(Session session, int positionsPerTick) {
        int remaining = Math.max(1, positionsPerTick);
        while (remaining > 0) {
            if (session.currentCollapseLayer == null
                    || session.currentCollapseLayerIndex >= session.currentCollapseLayer.size()) {
                if (!session.collapseLayerIterator.hasNext()) {
                    session.collapseQueueReady = true;
                    return;
                }
                session.currentCollapseLayer = session.collapseLayerIterator.next();
                session.currentCollapseLayerIndex = 0;
                continue;
            }

            int count = Math.min(remaining,
                    session.currentCollapseLayer.size() - session.currentCollapseLayerIndex);
            int end = session.currentCollapseLayerIndex + count;
            session.collapseQueue.addAll(
                    session.currentCollapseLayer.subList(session.currentCollapseLayerIndex, end));
            session.currentCollapseLayerIndex = end;
            remaining -= count;
        }

        if (session.currentCollapseLayer != null
                && session.currentCollapseLayerIndex >= session.currentCollapseLayer.size()
                && !session.collapseLayerIterator.hasNext()) {
            session.collapseQueueReady = true;
        }
    }

    private void finish(Session session) {
        if (active != session) {
            return;
        }
        cancel(session.warningTask);
        cancel(session.generationTask);
        cancel(session.activeTask);
        cancel(session.collapseTask);
        cancel(session.spiderSpawnTask);
        session.spiderSpawnTask = null;
        for (Location ore : new ArrayList<>(session.unstableOres)) {
            session.unstableOres.remove(ore);
        }
        for (Spider spider : session.riftSpiders) {
            if (spider.isValid()) {
                spider.remove();
            }
        }
        session.riftSpiders.clear();
        for (org.bukkit.entity.Silverfish silverfish : session.riftSilverfish) {
            if (silverfish.isValid()) {
                silverfish.remove();
            }
        }
        session.riftSilverfish.clear();
        for (ChunkState state : session.chunks.values()) {
            try {
                if (state.chunk().isForceLoaded() != state.wasForceLoaded()) {
                    state.chunk().setForceLoaded(state.wasForceLoaded());
                }
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Не удалось восстановить force-loaded чанк разлома: "
                        + exception.getMessage());
            }
        }
        bossBar.removeAll();
        bossBar.setVisible(false);
        active = null;
        broadcast("messages.finished", "");
    }

    private BarColor configuredBossBarColor() {
        String configured = config.getString("bossbar.fill-color", "BLUE");
        if (configured == null || configured.isBlank()) {
            return BarColor.BLUE;
        }
        try {
            return BarColor.valueOf(configured.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return BarColor.BLUE;
        }
    }

    private void updateBossBar(Session session) {
        if (active != session) {
            return;
        }

        long remaining;
        String statusKey;
        String fallbackStatus;
        double progress;

        if (session.phase == Phase.WARNING) {
            remaining = session.warningRemaining;
            statusKey = "warning";
            fallbackStatus = "Предвестники";
            progress = session.warningRemaining / (double) Math.max(1, session.warningTotal);
        } else if (session.phase == Phase.GENERATING) {
            remaining = 0;
            statusKey = "generating";
            fallbackStatus = "Генерация";
            progress = 1.0;
        } else if (session.phase == Phase.ACTIVE) {
            remaining = session.activeRemaining;
            statusKey = session.collapseWarned ? "collapse-warning" : "active";
            fallbackStatus = session.collapseWarned ? "Скоро схлопнется" : "Активен";
            progress = session.activeRemaining / (double) Math.max(1,
                    config.getLong("lifetime-seconds", 3600L));
        } else {
            remaining = Math.max(0, (session.collapseTotalTicks - session.collapseTicks) / 20);
            statusKey = "collapsing";
            fallbackStatus = "Схлопывается";
            progress = 1.0 - session.collapseTicks / (double) Math.max(1, session.collapseTotalTicks);
        }

        String status = config.getString("bossbar.statuses." + statusKey, fallbackStatus);
        String titleTemplate = config.getString("bossbar.format",
                "&b&lТЕКТОНИЧЕСКИЙ РАЗЛОМ&8: &f%status% &8| &7X: %x% Z: %z% &8| &b%time%");
        String title = coordinates(titleTemplate, session.center)
                .replace("%status%", status)
                .replace("%time%", formatTime(remaining));
        bossBar.setColor(configuredBossBarColor());
        bossBar.setTitle(Text.legacy(title));
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
        // BossBar is global for its viewers, not limited to the event's world.
        // Keep every online player subscribed, including players who use /rtp,
        // teleport to spawn, or travel to another world while the rift is active.
        for (Player player : Bukkit.getOnlinePlayers()) {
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

    /**
     * Adds a player who joins while the rift is already running.
     * The boss bar is global and must also be visible outside the rift world.
     */
    public void addBossBarViewer(Player player) {
        if (active == null || player == null || !player.isOnline()) {
            return;
        }
        if (!bossBar.getPlayers().contains(player)) {
            bossBar.addPlayer(player);
        }
        bossBar.setVisible(true);
    }

    /** Проверяет границы события с момента объявления предвестников, включая WARNING. */
    public boolean isInsideEventZone(Location location) {
        if (active == null || location == null || location.getWorld() == null
                || !Objects.equals(location.getWorld(), active.center.getWorld())) {
            return false;
        }
        double radius = Math.max(1.0, config.getDouble("quarantine.radius", 125.0));
        double dx = location.getX() - active.center.getX();
        double dz = location.getZ() - active.center.getZ();
        return dx * dx + dz * dz <= radius * radius;
    }

    public boolean isInsideQuarantine(Location location) {
        return active != null && active.phase != Phase.WARNING && isInsideEventZone(location);
    }

    public boolean isProtectedPlayerAction(Player player, Location location) {
        return player != null && !hasQuarantineBypass(player) && isInsideQuarantine(location);
    }

    public boolean hasActiveEvent() {
        return active != null || starting;
    }

    public boolean isRiftSpider(org.bukkit.entity.Entity entity) {
        return entity instanceof Spider spider
                && spider.getPersistentDataContainer().has(riftSpiderKey, PersistentDataType.BYTE);
    }

    /**
     * Создаёт чешуйницу только во время активной фазы разлома и ограничивает
     * число одновременно живых чешуйниц для всего события.
     */
    public void spawnRiftSilverfish(Player target) {
        Session session = active;
        if (session == null || session.phase != Phase.ACTIVE || target == null
                || !target.isOnline() || !Objects.equals(target.getWorld(), session.center.getWorld())) {
            return;
        }

        int maximum = Math.max(0, Math.min(64,
                config.getInt("instability.silverfish-max-count", 20)));
        if (maximum == 0) {
            return;
        }

        session.riftSilverfish.removeIf(silverfish ->
                silverfish == null || !silverfish.isValid() || silverfish.isDead());
        if (session.riftSilverfish.size() >= maximum) {
            return;
        }

        Location spawn = findSafeSilverfishSpawn(session, target);
        if (spawn == null) {
            return;
        }

        org.bukkit.entity.Silverfish silverfish =
                session.center.getWorld().spawn(spawn, org.bukkit.entity.Silverfish.class);
        silverfish.setCustomName(Text.legacy(config.getString(
                "instability.silverfish-name", "&8Чешуйница разлома")));
        silverfish.setCustomNameVisible(true);
        silverfish.setTarget(target);
        session.riftSilverfish.add(silverfish);
    }

    private Location findSafeSilverfishSpawn(Session session, Player target) {
        World world = session.center.getWorld();
        Location origin = target.getLocation();
        int baseX = origin.getBlockX();
        int baseY = origin.getBlockY();
        int baseZ = origin.getBlockZ();
        int[] yOffsets = {0, 1, -1, 2};

        // Ищем свободную площадку рядом с игроком, а не в сломанном блоке руды.
        for (int radius = 1; radius <= 2; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    int x = baseX + dx;
                    int z = baseZ + dz;
                    for (int yOffset : yOffsets) {
                        int feetY = baseY + yOffset;
                        if (feetY <= world.getMinHeight() || feetY + 1 >= world.getMaxHeight()) {
                            continue;
                        }
                        Material ground = world.getBlockAt(x, feetY - 1, z).getType();
                        if (!isSafeSpiderGround(ground)
                                || !world.getBlockAt(x, feetY, z).isPassable()
                                || !world.getBlockAt(x, feetY + 1, z).isPassable()) {
                            continue;
                        }

                        Location spawn = new Location(world, x + 0.5, feetY, z + 0.5);
                        if (!world.getWorldBorder().isInside(spawn)
                                || worldGuard.isProtected(spawn)
                                || worldGuard.isProtected(new Location(world, x + 0.5, feetY - 1, z + 0.5))) {
                            continue;
                        }
                        return spawn;
                    }
                }
            }
        }
        return null;
    }

    public boolean hasQuarantineBypass(Player player) {
        if (player == null) {
            return false;
        }
        String permission = config.getString("quarantine.bypass-permission", "cwairdrop.bypass");
        return permission != null && !permission.isBlank() && player.hasPermission(permission);
    }

    public boolean hasQuarantineActive() {
        return active != null && active.phase != Phase.WARNING;
    }

    public Location getCenter() {
        return active == null ? null : active.center.clone();
    }

    public LootTable getLootTable() {
        return lootTable;
    }

    public org.bukkit.configuration.file.FileConfiguration getConfig() {
        return config;
    }

    public boolean isUnstableOre(Location location) {
        return active != null && active.phase == Phase.ACTIVE && location != null
                && active.unstableOres.contains(location.getBlock().getLocation());
    }

    public boolean consumeUnstableOre(Location location) {
        return active != null && active.phase == Phase.ACTIVE && location != null
                && active.unstableOres.remove(location.getBlock().getLocation());
    }

    public boolean teleportToCenter(Player player) {
        if (active == null || player == null) {
            return false;
        }
        player.teleport(active.center.clone().add(0.5, 2.0, 0.5));
        return true;
    }

    public String getStatus() {
        if (active == null) {
            return starting
                    ? config.getString("status.searching", "поиск безопасного места")
                    : config.getString("status.inactive", "неактивен");
        }
        return switch (active.phase) {
            case WARNING -> config.getString("status.warning",
                    "предвестники: %seconds% сек.")
                    .replace("%seconds%", Integer.toString(active.warningRemaining));
            case GENERATING -> config.getString("status.generating", "генерация разлома");
            case ACTIVE -> config.getString("status.active", "карантин: %time%")
                    .replace("%time%", formatTime(active.activeRemaining));
            case COLLAPSING -> config.getString("status.collapsing", "схлопывание");
        };
    }

    public void sendStatus(org.bukkit.command.CommandSender sender) {
        if (active == null) {
            sender.sendMessage(Text.component(config.getString("messages.prefix", "")
                    + config.getString("messages.no-event", "&cСейчас нет активного разлома.")));
            return;
        }
        String message = config.getString("messages.status-active",
                "&fРазлом: &e%x%, %y%, %z% &7| &e%status%");
        message = coordinates(message, active.center).replace("%status%", getStatus());
        sender.sendMessage(Text.component(config.getString("messages.prefix", "") + message));
    }

    public void shutdown() {
        cancelStartSearch();
        if (active != null) {
            Session session = active;
            // При выключении плагина оставляем мир в консистентном состоянии и закрываем трещину.
            for (Map.Entry<Integer, List<BlockPos>> layer : session.layers.entrySet()) {
                Material fill = layer.getKey() < 0 ? Material.DEEPSLATE : Material.STONE;
                for (BlockPos pos : layer.getValue()) {
                    Block block = session.center.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                    BlockData originalSurfaceData = session.surfaceClearanceBlockData.remove(pos);
                    if (originalSurfaceData != null) {
                        block.setBlockData(originalSurfaceData, false);
                    } else if (block.getType() != Material.BEDROCK) {
                        block.setType(fill, false);
                    }
                }
            }
            finish(session);
        }
    }

    private void broadcast(String path, String token) {
        String message = config.getString(path, "");
        if (!token.isEmpty()) {
            message = message.replace("%token%", token);
        }
        broadcastRaw(config.getString("messages.prefix", "") + message);
    }

    private void broadcastRaw(String message) {
        Bukkit.broadcast(Text.component(message));
    }

    private String coordinates(String message, Location location) {
        return message.replace("%x%", Integer.toString(location.getBlockX()))
                .replace("%y%", Integer.toString(location.getBlockY()))
                .replace("%z%", Integer.toString(location.getBlockZ()));
    }

    private String formatTime(long seconds) {
        long safe = Math.max(0, seconds);
        long hours = safe / 3600;
        long minutes = (safe % 3600) / 60;
        long remainder = safe % 60;
        return hours > 0
                ? String.format("%02d:%02d:%02d", hours, minutes, remainder)
                : String.format("%02d:%02d", minutes, remainder);
    }

    private void cancel(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private static final class RiftStartSearch {
        private final World world;
        private final double centerX;
        private final double centerZ;
        private final double radius;
        private final int attemptsPerCandidate;
        private final int maximumCandidates;
        private final int length;
        private final int width;
        private final int minimumY;
        private int candidatesTried;
        private WorldEventLocationFinder.Search locationSearch;
        private Location candidate;
        private List<Double> headings;
        private RiftFootprintValidator validator;

        private RiftStartSearch(World world, double centerX, double centerZ,
                                double radius, int attemptsPerCandidate,
                                int maximumCandidates, int length, int width, int minimumY) {
            this.world = world;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.radius = radius;
            this.attemptsPerCandidate = attemptsPerCandidate;
            this.maximumCandidates = maximumCandidates;
            this.length = length;
            this.width = width;
            this.minimumY = minimumY;
        }
    }

    /**
     * Предварительно подготавливает точки проверки, а сами обращения к WorldGuard
     * выполняет ограниченным пакетом. Так проверка длинной полосы не занимает целый тик.
     */
    private static final class RiftFootprintValidator {
        private final World world;
        private final Location center;
        private final List<Double> headings;
        private final int width;
        private final int minimumY;
        private final int surfaceClearanceBlocks;

        private int stepIndex;
        private int laneIndex;
        private int currentSurfaceY;
        private int currentClearanceTopY;
        private int currentBlockX;
        private int currentBlockZ;
        private int nextCheckY;
        private int lastCheckedY = Integer.MIN_VALUE;
        private boolean laneInitialized;
        private boolean valid = true;
        private boolean finished;

        private RiftFootprintValidator(World world, Location center,
                                       List<Double> headings, int width, int minimumY,
                                       int surfaceClearanceBlocks) {
            this.world = world;
            this.center = center.clone();
            this.headings = headings;
            this.width = width;
            this.minimumY = minimumY;
            this.surfaceClearanceBlocks = surfaceClearanceBlocks;
            this.finished = headings.isEmpty();
        }

        private void advance(WorldGuardHook worldGuard, ClaimProtectionHook claimProtection,
                              int checksPerTick) {
            int remaining = Math.max(1, checksPerTick);
            while (!finished && remaining > 0) {
                if (!laneInitialized) {
                    if (stepIndex >= headings.size()) {
                        finished = true;
                        break;
                    }

                    double angle = headings.get(stepIndex);
                    int x = (int) Math.round(center.getX() + Math.cos(angle) * stepIndex);
                    int z = (int) Math.round(center.getZ() + Math.sin(angle) * stepIndex);
                    double offset = laneIndex - (width - 1) / 2.0;
                    currentBlockX = x + (int) Math.round(-Math.sin(angle) * offset);
                    currentBlockZ = z + (int) Math.round(Math.cos(angle) * offset);
                    currentSurfaceY = world.getHighestBlockYAt(currentBlockX, currentBlockZ);
                    if (currentSurfaceY <= minimumY
                            || world.getBiome(currentBlockX, currentSurfaceY, currentBlockZ)
                            .name().contains("OCEAN")) {
                        valid = false;
                        finished = true;
                        return;
                    }

                    Location surface = new Location(world, currentBlockX + 0.5,
                            currentSurfaceY + 1.0, currentBlockZ + 0.5);
                    if (!world.getWorldBorder().isInside(surface)
                            || claimProtection.isClaimed(surface)) {
                        valid = false;
                        finished = true;
                        return;
                    }

                    currentClearanceTopY = Math.min(world.getMaxHeight() - 1,
                            currentSurfaceY + surfaceClearanceBlocks);
                    nextCheckY = minimumY;
                    lastCheckedY = Integer.MIN_VALUE;
                    laneInitialized = true;
                }

                if (nextCheckY <= currentClearanceTopY) {
                    Location checkLocation = new Location(
                            world, currentBlockX, nextCheckY, currentBlockZ);
                    if (worldGuard.isProtected(checkLocation)
                            || claimProtection.isInsideWeelsBlockPrivate(checkLocation)) {
                        valid = false;
                        finished = true;
                        return;
                    }
                    lastCheckedY = nextCheckY;
                    // Проверяем каждый уровень высоты: шаг в 8 блоков мог пропустить
                    // небольшой вертикальный WorldGuard-регион между контрольными точками.
                    nextCheckY++;
                    remaining--;
                    continue;
                }

                if (lastCheckedY != currentClearanceTopY) {
                    Location topCheckLocation = new Location(
                            world, currentBlockX, currentClearanceTopY, currentBlockZ);
                    if (worldGuard.isProtected(topCheckLocation)
                            || claimProtection.isInsideWeelsBlockPrivate(topCheckLocation)) {
                        valid = false;
                        finished = true;
                        return;
                    }
                    lastCheckedY = currentClearanceTopY;
                    remaining--;
                    continue;
                }

                laneInitialized = false;
                laneIndex++;
                if (laneIndex >= width) {
                    laneIndex = 0;
                    stepIndex++;
                }
            }

            if (!finished && stepIndex >= headings.size() && !laneInitialized) {
                finished = true;
            }
        }

        private boolean isFinished() {
            return finished;
        }

        private boolean isValid() {
            return valid;
        }
    }

    private enum Phase {
        WARNING,
        GENERATING,
        ACTIVE,
        COLLAPSING
    }

    private record BlockPos(int x, int y, int z) {
    }

    private record ChunkPos(int x, int z) {
    }

    private record RiftCandidate(Location center, List<Double> headings) {
    }

    private static final class SpiderSpawnSearch {
        private final int requested;
        private final int maximumAttempts;
        private final double spiderHealth;
        private final double spiderDamage;
        private final String displayName;
        private final List<Location> safeSpawns = new ArrayList<>();
        private int attempts;

        private SpiderSpawnSearch(int requested, int maximumAttempts,
                                  double spiderHealth, double spiderDamage,
                                  String displayName) {
            this.requested = requested;
            this.maximumAttempts = maximumAttempts;
            this.spiderHealth = spiderHealth;
            this.spiderDamage = spiderDamage;
            this.displayName = displayName;
        }
    }

    private record ChunkState(Chunk chunk, boolean wasForceLoaded) {
    }

    private static final class Session {
        private final Location center;
        private final int warningTotal;
        private final List<Double> riftHeadings;
        private int warningRemaining;
        private int lastNauseaPulse;
        private int activeRemaining;
        private Phase phase = Phase.WARNING;
        private BukkitTask warningTask;
        private BukkitTask generationTask;
        private BukkitTask activeTask;
        private BukkitTask collapseTask;
        private BukkitTask spiderSpawnTask;
        private boolean chunkLoadPending;
        private boolean chunkLoadFailed;
        private final NavigableMap<Integer, List<BlockPos>> layers = new TreeMap<>();
        private final Set<BlockPos> geometryPositions = new HashSet<>();
        private final Set<BlockPos> surfaceClearancePositions = new HashSet<>();
        private final Map<BlockPos, BlockData> surfaceClearanceBlockData = new HashMap<>();
        private final List<Integer> riftSurfaceHeights = new ArrayList<>();
        private final List<Spider> riftSpiders = new ArrayList<>();
        private final List<org.bukkit.entity.Silverfish> riftSilverfish = new ArrayList<>();
        private List<BlockPos> generationQueue = List.of();
        private Iterator<List<BlockPos>> generationLayerIterator;
        private List<BlockPos> currentGenerationLayer;
        private int currentGenerationLayerIndex;
        private boolean generationQueueReady;
        private List<ChunkPos> chunksToForceLoad = List.of();
        private int chunkLoadIndex;
        private boolean chunksReady;
        private double oreWallChance;
        private double ancientDebrisChance;
        private List<Material> generationOres = List.of();
        private int generationIndex;
        private final Set<Location> unstableOres = new HashSet<>();
        private final Map<Long, ChunkState> chunks = new HashMap<>();
        private boolean collapseWarned;
        private int collapseTicks;
        private int collapseTotalTicks;
        private int collapseLayerIndex;
        private Iterator<List<BlockPos>> collapseLayerIterator;
        private List<BlockPos> currentCollapseLayer;
        private int currentCollapseLayerIndex;
        private boolean collapseQueueReady;
        private final Set<BlockPos> wallPositions = new HashSet<>();
        private final Set<ChunkPos> affectedChunks = new HashSet<>();
        private int geometryStep;
        private int geometryTopWidth;
        private int geometryBottomWidth;
        private int geometryMinimumY;
        private boolean geometryReady;
        private List<BlockPos> collapseQueue = List.of();
        private int collapseBlockIndex;

        private Session(Location center, int warningSeconds, List<Double> riftHeadings) {
            this.center = center.clone();
            this.warningTotal = warningSeconds;
            this.warningRemaining = warningSeconds;
            this.riftHeadings = riftHeadings;
        }
    }
}
