package me.clacyworld.cwairdrop.manager;

import me.clacyworld.cwairdrop.loot.LootTable;
import me.clacyworld.cwairdrop.util.Text;
import me.clacyworld.cwairdrop.util.WorldEventLocationFinder;
import me.clacyworld.cwairdrop.util.WorldGuardHook;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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

    private final JavaPlugin plugin;
    private final WorldGuardHook worldGuard;
    private final org.bukkit.configuration.file.FileConfiguration config;
    private final LootTable lootTable;
    private final NamespacedKey riftSpiderKey;
    private final Random random = new Random();
    private final BossBar bossBar = Bukkit.createBossBar("", BarColor.RED, BarStyle.SOLID);
    private Session active;
    private BukkitTask startSearchTask;
    private boolean starting;
    private RiftStartSearch pendingStart;

    public RazlomManager(JavaPlugin plugin, WorldGuardHook worldGuard,
                         org.bukkit.configuration.file.FileConfiguration config,
                         LootTable lootTable) {
        this.plugin = plugin;
        this.worldGuard = worldGuard;
        this.config = config;
        this.lootTable = lootTable;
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
            Location candidate = search.locationSearch.next(8);
            if (candidate == null) {
                if (search.locationSearch.isFinished()) {
                    advanceRiftCandidate(search);
                }
                return;
            }

            search.candidate = candidate;
            search.headings = createRiftHeadings(search.length);
            search.validator = new RiftFootprintValidator(
                    search.world, candidate, search.headings, search.width, search.minimumY);
            if (search.validator.isFinished() && !search.validator.isValid()) {
                advanceRiftCandidate(search);
            }
            return;
        }

        search.validator.advance(worldGuard, search.world, 64);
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

    /**
     * Проверяет весь маршрут, ширину, береговую линию и вертикальные срезы будущей трещины.
     * Если каньон пересекает океан, WorldBorder или приват, выбирается другой эпицентр.
     */
    private boolean isRiftFootprintOutsideRegions(World world, Location center,
                                                  List<Double> headings, int width,
                                                  int minimumY) {
        double centerX = center.getX();
        double centerZ = center.getZ();
        for (int step = 0; step < headings.size(); step++) {
            double angle = headings.get(step);
            int x = (int) Math.round(centerX + Math.cos(angle) * step);
            int z = (int) Math.round(centerZ + Math.sin(angle) * step);
            int surfaceY = world.getHighestBlockYAt(x, z);
            if (surfaceY <= minimumY || world.getBiome(x, surfaceY, z).name().contains("OCEAN")) {
                return false;
            }

            for (int index = 0; index < width; index++) {
                double offset = index - (width - 1) / 2.0;
                int blockX = x + (int) Math.round(-Math.sin(angle) * offset);
                int blockZ = z + (int) Math.round(Math.cos(angle) * offset);
                Location surface = new Location(world, blockX + 0.5, surfaceY + 1.0, blockZ + 0.5);
                if (!world.getWorldBorder().isInside(surface)
                        || world.getBiome(blockX, surfaceY, blockZ).name().contains("OCEAN")) {
                    return false;
                }

                // Защищаем не только поверхность и дно, но и вертикальные приватные участки.
                for (int checkY = minimumY; checkY <= surfaceY; checkY += 8) {
                    if (worldGuard.isProtected(new Location(world, blockX, checkY, blockZ))) {
                        return false;
                    }
                }
                if (worldGuard.isProtected(new Location(world, blockX, surfaceY, blockZ))) {
                    return false;
                }
            }
        }
        return true;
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

        int blocksPerTick = Math.max(1,
                Math.min(120, config.getInt("rift.blocks-per-tick", 100)));
        session.generationTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.GENERATING) {
                cancel(session.generationTask);
                return;
            }

            // Сначала постепенно подготавливаем геометрию, затем меняем блоки.
            if (!session.geometryReady) {
                buildRiftGeometryBatch(session, 2);
                if (session.geometryReady && session.generationQueue.isEmpty()) {
                    cancel(session.generationTask);
                    finish(session);
                    broadcast("messages.start-failed", "");
                }
                return;
            }

            int processed = 0;
            while (processed < blocksPerTick
                    && session.generationIndex < session.generationQueue.size()) {
                BlockPos pos = session.generationQueue.get(session.generationIndex++);
                Block block = session.center.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                if (block.getType() == Material.BEDROCK) {
                    processed++;
                    continue;
                }

                Material ore = session.oreAt.get(pos);
                if (ore != null && !block.getType().isAir() && block.getType().isSolid()) {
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
        session.riftSurfaceHeights.clear();
    }

    /**
     * Формирует несколько продольных срезов за тик вместо подготовки всей трещины сразу.
     */
    private void buildRiftGeometryBatch(Session session, int stepsPerTick) {
        World world = session.center.getWorld();
        int length = session.riftHeadings.size();
        int endStep = Math.min(length, session.geometryStep + Math.max(1, stepsPerTick));
        double centerX = session.center.getX();
        double centerZ = session.center.getZ();

        for (int step = session.geometryStep; step < endStep; step++) {
            double angle = session.riftHeadings.get(step);
            int x = (int) Math.round(centerX + Math.cos(angle) * step);
            int z = (int) Math.round(centerZ + Math.sin(angle) * step);
            int surfaceY = world.getHighestBlockYAt(x, z);
            session.riftSurfaceHeights.add(surfaceY);
            if (surfaceY <= session.geometryMinimumY) {
                continue;
            }

            int height = Math.max(1, surfaceY - session.geometryMinimumY);
            for (int y = session.geometryMinimumY; y <= surfaceY; y++) {
                double depthRatio = (surfaceY - y) / (double) height;
                int width = (int) Math.round(session.geometryTopWidth
                        - (session.geometryTopWidth - session.geometryBottomWidth) * depthRatio);
                width = Math.max(1, width);
                double perpendicularX = -Math.sin(angle);
                double perpendicularZ = Math.cos(angle);

                for (int index = 0; index < width; index++) {
                    double offset = index - (width - 1) / 2.0;
                    int blockX = x + (int) Math.round(perpendicularX * offset);
                    int blockZ = z + (int) Math.round(perpendicularZ * offset);
                    BlockPos pos = new BlockPos(blockX, y, blockZ);
                    session.layers.computeIfAbsent(y, ignored -> new ArrayList<>()).add(pos);
                    if (index == 0 || index == width - 1 || y == session.geometryMinimumY) {
                        session.wallPositions.add(pos);
                    }
                }
            }
        }

        session.geometryStep = endStep;
        if (endStep < length) {
            return;
        }

        finalizeRiftGeometry(session);
        session.geometryReady = true;
    }

    private void finalizeRiftGeometry(Session session) {
        World world = session.center.getWorld();
        session.generationQueue = new ArrayList<>();
        for (List<BlockPos> layer : session.layers.descendingMap().values()) {
            session.generationQueue.addAll(layer);
        }

        List<BlockPos> candidates = new ArrayList<>(session.wallPositions);
        Collections.shuffle(candidates);
        double wallChance = Math.max(0.0, Math.min(100.0,
                config.getDouble("rift.ore-wall-chance", 18.0)));
        int oreCount = (int) Math.round(candidates.size() * wallChance / 100.0);
        double ancientChance = Math.max(0.0, Math.min(100.0,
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

        for (int index = 0; index < oreCount && index < candidates.size(); index++) {
            BlockPos pos = candidates.get(index);
            Material existing = world.getBlockAt(pos.x(), pos.y(), pos.z()).getType();
            if (existing.isAir() || existing == Material.BEDROCK || !existing.isSolid()) {
                continue;
            }
            Material ore = random.nextDouble() * 100.0 < ancientChance
                    ? Material.ANCIENT_DEBRIS : ores.get(random.nextInt(ores.size()));
            session.oreAt.put(pos, ore);
        }

        // Фиксируем исходное состояние только затрагиваемых чанков до изменения блоков.
        for (List<BlockPos> layer : session.layers.values()) {
            for (BlockPos pos : layer) {
                int chunkX = pos.x() >> 4;
                int chunkZ = pos.z() >> 4;
                long key = (((long) chunkX) << 32) ^ (chunkZ & 0xffffffffL);
                if (session.chunks.containsKey(key)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(chunkX, chunkZ);
                session.chunks.put(key, new ChunkState(chunk, chunk.isForceLoaded()));
                chunk.setForceLoaded(true);
            }
        }
    }

    private void spawnRiftSpiders(Session session) {
        World world = session.center.getWorld();
        int minimumSpiders = Math.max(1, config.getInt("rift.spiders.min-count", 2));
        int maximumSpiders = Math.max(minimumSpiders,
                config.getInt("rift.spiders.max-count", 5));
        int requested = random.nextInt(minimumSpiders, maximumSpiders + 1);
        double spiderHealth = Math.max(1.0,
                config.getDouble("rift.spiders.health", 40.0));
        double spiderDamage = Math.max(0.0,
                config.getDouble("rift.spiders.attack-damage", 4.0));
        int spawned = 0;
        int attempts = 0;
        int maximumAttempts = requested * 20;
        String displayName = config.getString(
                "rift.spiders.name", "&8&lОбитатели разлома");

        while (spawned < requested && attempts++ < maximumAttempts) {
            if (session.riftHeadings.isEmpty()
                    || session.riftSurfaceHeights.size() != session.riftHeadings.size()) {
                break;
            }

            int step = random.nextInt(session.riftHeadings.size());
            double angle = session.riftHeadings.get(step);
            int x = (int) Math.round(session.center.getX() + Math.cos(angle) * step);
            int z = (int) Math.round(session.center.getZ() + Math.sin(angle) * step);
            int feetY = session.riftSurfaceHeights.get(step) - 1;
            if (feetY <= world.getMinHeight() || feetY + 1 >= world.getMaxHeight()) {
                continue;
            }

            Location spawn = new Location(world, x + 0.5, feetY, z + 0.5);
            if (!spawn.getBlock().isPassable()
                    || !spawn.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()
                    || worldGuard.isProtected(spawn)) {
                continue;
            }

            Spider spider = world.spawn(spawn, Spider.class);
            spider.setCustomName(Text.legacy(displayName));
            spider.setCustomNameVisible(true);
            spider.setPersistent(true);
            spider.setRemoveWhenFarAway(false);
            AttributeInstance maxHealth = spider.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                maxHealth.setBaseValue(spiderHealth);
            }
            spider.setHealth(spiderHealth);
            AttributeInstance attackDamage = spider.getAttribute(Attribute.ATTACK_DAMAGE);
            if (attackDamage != null) {
                attackDamage.setBaseValue(spiderDamage);
            }
            spider.getPersistentDataContainer().set(
                    riftSpiderKey, PersistentDataType.BYTE, (byte) 1);
            session.riftSpiders.add(spider);
            spawned++;
        }

        if (spawned < requested) {
            plugin.getLogger().warning("В разломе удалось разместить только "
                    + spawned + " из " + requested + " пауков.");
        }
    }

    private void buildRiftGeometry(Session session) {
        World world = session.center.getWorld();
        int length = Math.max(10, Math.min(100, config.getInt("rift.length", 45)));
        int widthMin = Math.max(1, config.getInt("rift.width-min", 3));
        int widthMax = Math.max(widthMin, config.getInt("rift.width-max", 5));
        int topWidth = widthMin + random.nextInt(widthMax - widthMin + 1);
        int bottomWidth = Math.max(1, topWidth - 2);
        int minimumY = Math.max(world.getMinHeight(), config.getInt("rift.minimum-y", -50));

        double centerX = session.center.getX();
        double centerZ = session.center.getZ();
        Set<BlockPos> walls = new HashSet<>();
        session.riftSurfaceHeights.clear();

        for (int step = 0; step < length; step++) {
            double angle = session.riftHeadings.get(step);
            int x = (int) Math.round(centerX + Math.cos(angle) * step);
            int z = (int) Math.round(centerZ + Math.sin(angle) * step);
            int surfaceY = world.getHighestBlockYAt(x, z);
            session.riftSurfaceHeights.add(surfaceY);
            if (surfaceY <= minimumY) {
                continue;
            }

            int height = Math.max(1, surfaceY - minimumY);
            for (int y = minimumY; y <= surfaceY; y++) {
                double depthRatio = (surfaceY - y) / (double) height;
                int width = (int) Math.round(topWidth - (topWidth - bottomWidth) * depthRatio);
                width = Math.max(1, width);
                double perpendicularX = -Math.sin(angle);
                double perpendicularZ = Math.cos(angle);

                for (int index = 0; index < width; index++) {
                    double offset = index - (width - 1) / 2.0;
                    int blockX = x + (int) Math.round(perpendicularX * offset);
                    int blockZ = z + (int) Math.round(perpendicularZ * offset);
                    BlockPos pos = new BlockPos(blockX, y, blockZ);
                    session.layers.computeIfAbsent(y, ignored -> new ArrayList<>()).add(pos);
                    if (index == 0 || index == width - 1 || y == minimumY) {
                        walls.add(pos);
                    }
                }
            }
        }

        session.generationQueue = new ArrayList<>();
        for (List<BlockPos> layer : session.layers.descendingMap().values()) {
            session.generationQueue.addAll(layer);
        }

        List<BlockPos> candidates = new ArrayList<>(walls);
        Collections.shuffle(candidates);
        double wallChance = Math.max(0.0, Math.min(100.0,
                config.getDouble("rift.ore-wall-chance", 25.0)));
        int oreCount = (int) Math.round(candidates.size() * wallChance / 100.0);
        double ancientChance = Math.max(0.0, Math.min(100.0,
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

        for (int index = 0; index < oreCount && index < candidates.size(); index++) {
            BlockPos pos = candidates.get(index);
            Material existing = world.getBlockAt(pos.x(), pos.y(), pos.z()).getType();
            if (existing.isAir() || existing == Material.BEDROCK || !existing.isSolid()) {
                continue;
            }
            Material ore = random.nextDouble() * 100.0 < ancientChance
                    ? Material.ANCIENT_DEBRIS : ores.get(random.nextInt(ores.size()));
            session.oreAt.put(pos, ore);
        }

        // Фиксируем исходное состояние force-loaded для каждого затронутого чанка.
        for (List<BlockPos> layer : session.layers.values()) {
            for (BlockPos pos : layer) {
                int chunkX = pos.x() >> 4;
                int chunkZ = pos.z() >> 4;
                long key = (((long) chunkX) << 32) ^ (chunkZ & 0xffffffffL);
                if (session.chunks.containsKey(key)) {
                    continue;
                }
                Chunk chunk = world.getChunkAt(chunkX, chunkZ);
                session.chunks.put(key, new ChunkState(chunk, chunk.isForceLoaded()));
                chunk.setForceLoaded(true);
            }
        }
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
        session.sortedLayers = new ArrayList<>(session.layers.keySet());
        Collections.sort(session.sortedLayers);
        session.collapseQueue = new ArrayList<>();
        for (int y : session.sortedLayers) {
            session.collapseQueue.addAll(session.layers.getOrDefault(y, List.of()));
        }
        session.collapseBlockIndex = 0;
        updateBossBar(session);

        int blocksPerTick = Math.max(1,
                Math.min(120, config.getInt("collapse.blocks-per-tick", 100)));
        session.collapseTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (active != session || session.phase != Phase.COLLAPSING) {
                cancel(session.collapseTask);
                return;
            }

            session.collapseTicks++;
            int processed = 0;
            while (processed < blocksPerTick
                    && session.collapseBlockIndex < session.collapseQueue.size()) {
                BlockPos pos = session.collapseQueue.get(session.collapseBlockIndex++);
                Block block = session.center.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                if (block.getType() != Material.BEDROCK) {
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

    private void finish(Session session) {
        if (active != session) {
            return;
        }
        cancel(session.warningTask);
        cancel(session.generationTask);
        cancel(session.activeTask);
        cancel(session.collapseTask);
        for (Location ore : new ArrayList<>(session.unstableOres)) {
            session.unstableOres.remove(ore);
        }
        for (Spider spider : session.riftSpiders) {
            if (spider.isValid()) {
                spider.remove();
            }
        }
        session.riftSpiders.clear();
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

    private void updateBossBar(Session session) {
        if (active != session) {
            return;
        }
        long remaining;
        String titleTemplate;
        double progress;
        if (session.phase == Phase.WARNING) {
            remaining = session.warningRemaining;
            titleTemplate = config.getString("bossbar.title",
                    "&c&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8| &fX: %x% Z: %z% &8| &e%time%");
            progress = session.warningRemaining / (double) Math.max(1, session.warningTotal);
        } else if (session.phase == Phase.ACTIVE) {
            remaining = session.activeRemaining;
            String activeTitlePath = session.collapseWarned
                    ? "bossbar.warning-title" : "bossbar.title";
            titleTemplate = config.getString(activeTitlePath,
                    config.getString("bossbar.title",
                            "&c&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8| &fX: %x% Z: %z% &8| &e%time%"));
            progress = session.activeRemaining / (double) Math.max(1,
                    config.getLong("lifetime-seconds", 3600L));
        } else if (session.phase == Phase.COLLAPSING) {
            remaining = Math.max(0, (session.collapseTotalTicks - session.collapseTicks) / 20);
            titleTemplate = config.getString("bossbar.warning-title",
                    "&c&lРАЗЛОМ СХЛОПЫВАЕТСЯ &8| &fX: %x% Z: %z% &8| &e%time%");
            progress = 1.0 - session.collapseTicks / (double) Math.max(1, session.collapseTotalTicks);
        } else {
            remaining = 0;
            titleTemplate = config.getString("bossbar.title",
                    "&c&lТЕКТОНИЧЕСКИЙ РАЗЛОМ &8| &fX: %x% Z: %z% &8| &eОткрывается...");
            progress = 1.0;
        }

        String title = coordinates(titleTemplate, session.center)
                .replace("%time%", formatTime(remaining));
        bossBar.setTitle(Text.legacy(title));
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
        for (Player player : session.center.getWorld().getPlayers()) {
            if (!bossBar.getPlayers().contains(player)) {
                bossBar.addPlayer(player);
            }
        }
        for (Player player : new ArrayList<>(bossBar.getPlayers())) {
            if (!player.isOnline() || !Objects.equals(player.getWorld(), session.center.getWorld())) {
                bossBar.removePlayer(player);
            }
        }
        bossBar.setVisible(true);
    }

    public boolean isInsideQuarantine(Location location) {
        if (active == null || location == null || location.getWorld() == null
                || active.phase == Phase.WARNING
                || !Objects.equals(location.getWorld(), active.center.getWorld())) {
            return false;
        }
        double radius = Math.max(1.0, config.getDouble("quarantine.radius", 125.0));
        return location.distanceSquared(active.center) <= radius * radius;
    }

    public boolean isProtectedPlayerAction(Player player, Location location) {
        if (player == null || !isInsideQuarantine(location)) {
            return false;
        }
        String permission = config.getString("quarantine.bypass-permission", "cwairdrop.bypass");
        boolean bypass = player.hasPermission(AirDropManager.ADMIN_PERMISSION);
        if (permission != null && !permission.isBlank()) {
            bypass = bypass || player.hasPermission(permission);
        }
        return !bypass;
    }

    public boolean hasActiveEvent() {
        return active != null || starting;
    }

    public boolean isRiftSpider(org.bukkit.entity.Entity entity) {
        return entity instanceof Spider spider
                && spider.getPersistentDataContainer().has(riftSpiderKey, PersistentDataType.BYTE);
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

    public boolean consumeUnstableOre(Location location) {
        return active != null && location != null && active.unstableOres.remove(location.getBlock().getLocation());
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
                    if (block.getType() != Material.BEDROCK) {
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
        private final List<BlockPos> checks = new ArrayList<>();
        private int index;
        private boolean valid = true;
        private boolean finished;

        private RiftFootprintValidator(World world, Location center,
                                       List<Double> headings, int width, int minimumY) {
            double centerX = center.getX();
            double centerZ = center.getZ();
            for (int step = 0; step < headings.size(); step++) {
                double angle = headings.get(step);
                int x = (int) Math.round(centerX + Math.cos(angle) * step);
                int z = (int) Math.round(centerZ + Math.sin(angle) * step);
                int surfaceY = world.getHighestBlockYAt(x, z);
                if (surfaceY <= minimumY
                        || world.getBiome(x, surfaceY, z).name().contains("OCEAN")) {
                    valid = false;
                    finished = true;
                    return;
                }

                for (int lane = 0; lane < width; lane++) {
                    double offset = lane - (width - 1) / 2.0;
                    int blockX = x + (int) Math.round(-Math.sin(angle) * offset);
                    int blockZ = z + (int) Math.round(Math.cos(angle) * offset);
                    Location surface = new Location(world, blockX + 0.5,
                            surfaceY + 1.0, blockZ + 0.5);
                    if (!world.getWorldBorder().isInside(surface)
                            || world.getBiome(blockX, surfaceY, blockZ).name().contains("OCEAN")) {
                        valid = false;
                        finished = true;
                        return;
                    }

                    for (int checkY = minimumY; checkY <= surfaceY; checkY += 8) {
                        checks.add(new BlockPos(blockX, checkY, blockZ));
                    }
                    checks.add(new BlockPos(blockX, surfaceY, blockZ));
                }
            }
            finished = checks.isEmpty();
        }

        private void advance(WorldGuardHook worldGuard, World world, int checksPerTick) {
            if (finished) {
                return;
            }
            int end = Math.min(checks.size(), index + Math.max(1, checksPerTick));
            while (index < end) {
                BlockPos pos = checks.get(index++);
                if (worldGuard.isProtected(new Location(world, pos.x(), pos.y(), pos.z()))) {
                    valid = false;
                    finished = true;
                    return;
                }
            }
            if (index >= checks.size()) {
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

    private record RiftCandidate(Location center, List<Double> headings) {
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
        private final NavigableMap<Integer, List<BlockPos>> layers = new TreeMap<>();
        private final List<Integer> riftSurfaceHeights = new ArrayList<>();
        private final List<Spider> riftSpiders = new ArrayList<>();
        private List<BlockPos> generationQueue = List.of();
        private int generationIndex;
        private final Map<BlockPos, Material> oreAt = new HashMap<>();
        private final Set<Location> unstableOres = new HashSet<>();
        private final Map<Long, ChunkState> chunks = new HashMap<>();
        private boolean collapseWarned;
        private int collapseTicks;
        private int collapseTotalTicks;
        private int collapseLayerIndex;
        private List<Integer> sortedLayers = List.of();
        private final Set<BlockPos> wallPositions = new HashSet<>();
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
