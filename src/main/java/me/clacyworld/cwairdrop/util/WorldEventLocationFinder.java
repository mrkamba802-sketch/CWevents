package me.clacyworld.cwairdrop.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Общий поиск безопасной поверхности исключительно в переданном мире.
 * Search выполняет ограниченное число проверок за один вызов, чтобы поиск
 * можно было безопасно распределить между тиками основного потока.
 */
public final class WorldEventLocationFinder {

    private WorldEventLocationFinder() {
    }

    public static Search createSearch(World world, WorldGuardHook worldGuard,
                                      double centerX, double centerZ,
                                      double radius, int attempts) {
        return new Search(world, worldGuard, centerX, centerZ, radius, attempts);
    }

    /**
     * Синхронный адаптер для совместимости с прежними вызовами.
     * Новые запуски событий должны использовать createSearch() и небольшие пакеты.
     */
    public static Location findSurface(World world, WorldGuardHook worldGuard,
                                       double centerX, double centerZ,
                                       double radius, int attempts) {
        Search search = createSearch(world, worldGuard, centerX, centerZ, radius, attempts);
        return search.next(Integer.MAX_VALUE);
    }

    public static final class Search {
        private final World world;
        private final WorldGuardHook worldGuard;
        private final double centerX;
        private final double centerZ;
        private final double radius;
        private final int maximumRandomAttempts;
        private final List<Column> fallbackColumns;
        private int randomAttempts;
        private int fallbackIndex;
        private boolean finished;

        private Search(World world, WorldGuardHook worldGuard,
                       double centerX, double centerZ, double radius, int attempts) {
            this.world = world;
            this.worldGuard = worldGuard;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.radius = Math.max(1.0, radius);
            this.maximumRandomAttempts = Math.max(100, attempts);
            this.fallbackColumns = createFallbackColumns(centerX, centerZ, this.radius);
            this.finished = world == null;
        }

        /**
         * Возвращает безопасную точку либо null, если пакет не нашёл её.
         * За один вызов проверяется не более checksPerCall колонок.
         */
        public Location next(int checksPerCall) {
            if (finished) {
                return null;
            }

            int budget = Math.max(1, checksPerCall);
            while (budget-- > 0) {
                int x;
                int z;
                if (randomAttempts < maximumRandomAttempts) {
                    randomAttempts++;
                    double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2.0);
                    double distance = Math.sqrt(ThreadLocalRandom.current().nextDouble()) * radius;
                    x = (int) Math.floor(centerX + Math.cos(angle) * distance);
                    z = (int) Math.floor(centerZ + Math.sin(angle) * distance);
                } else if (fallbackIndex < fallbackColumns.size()) {
                    Column column = fallbackColumns.get(fallbackIndex++);
                    x = column.x();
                    z = column.z();
                } else {
                    finished = true;
                    return null;
                }

                Location safe = validateColumn(world, worldGuard, x, z);
                if (safe != null) {
                    return safe;
                }
            }

            if (randomAttempts >= maximumRandomAttempts
                    && fallbackIndex >= fallbackColumns.size()) {
                finished = true;
            }
            return null;
        }

        public boolean isFinished() {
            return finished;
        }

        private static List<Column> createFallbackColumns(double centerX, double centerZ,
                                                           double radius) {
            List<Column> columns = new ArrayList<>(512);
            int baseX = (int) Math.floor(centerX);
            int baseZ = (int) Math.floor(centerZ);
            int maxRing = Math.max(8, (int) Math.min(64, radius / 16.0));
            for (int ring = 1; ring <= maxRing && columns.size() < 512; ring++) {
                int offset = ring * 16;
                for (int i = -ring; i <= ring && columns.size() < 512; i++) {
                    columns.add(new Column(baseX + i * 16, baseZ - offset));
                    if (columns.size() < 512) {
                        columns.add(new Column(baseX + i * 16, baseZ + offset));
                    }
                }
                for (int i = -ring + 1; i < ring && columns.size() < 512; i++) {
                    columns.add(new Column(baseX - offset, baseZ + i * 16));
                    if (columns.size() < 512) {
                        columns.add(new Column(baseX + offset, baseZ + i * 16));
                    }
                }
            }
            return List.copyOf(columns);
        }
    }

    private static Location validateColumn(World world, WorldGuardHook worldGuard,
                                           int x, int z) {
        int highestY = world.getHighestBlockYAt(x, z);
        if (highestY <= world.getMinHeight() || highestY + 2 >= world.getMaxHeight()) {
            return null;
        }

        Material groundType = world.getBlockAt(x, highestY, z).getType();
        if (!groundType.isSolid() || isUnsafeGround(groundType)) {
            return null;
        }
        if (world.getBiome(x, highestY, z).name().contains("OCEAN")) {
            return null;
        }
        if (!world.getBlockAt(x, highestY + 1, z).isPassable()
                || !world.getBlockAt(x, highestY + 2, z).isPassable()) {
            return null;
        }

        Location candidate = new Location(world, x + 0.5, highestY + 1.0, z + 0.5);
        if (!world.getWorldBorder().isInside(candidate)
                || worldGuard.isProtected(candidate)
                || worldGuard.isProtected(candidate.clone().add(0.0, -1.0, 0.0))) {
            return null;
        }
        return candidate;
    }

    private static boolean isUnsafeGround(Material material) {
        return switch (material) {
            case WATER, LAVA, CACTUS, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE,
                    SWEET_BERRY_BUSH, POWDER_SNOW, FIRE, SOUL_FIRE, WITHER_ROSE -> true;
            default -> material.name().endsWith("_LEAVES");
        };
    }

    private record Column(int x, int z) {
    }
}
