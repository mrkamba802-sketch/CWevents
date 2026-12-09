package me.clacyworld.cwairdrop.util;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Общий поиск безопасной поверхности исключительно в переданном мире.
 * Кандидаты в регионах WorldGuard пропускаются.
 */
public final class WorldEventLocationFinder {

    private WorldEventLocationFinder() {
    }

    public static Location findSurface(World world, WorldGuardHook worldGuard,
                                       double centerX, double centerZ,
                                       double radius, int attempts) {
        if (world == null) {
            return null;
        }
        int tries = Math.max(100, attempts);
        for (int attempt = 0; attempt < tries; attempt++) {
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2.0);
            double distance = Math.sqrt(ThreadLocalRandom.current().nextDouble()) * Math.max(1.0, radius);
            int x = (int) Math.floor(centerX + Math.cos(angle) * distance);
            int z = (int) Math.floor(centerZ + Math.sin(angle) * distance);
            Location safe = validateColumn(world, worldGuard, x, z);
            if (safe != null) {
                return safe;
            }
        }

        // Детерминированный резервный поиск вокруг спавна уменьшает шанс отказа,
        // если большая часть случайных кандидатов попала в приватные регионы.
        int maxRing = Math.max(8, (int) Math.min(64, radius / 16.0));
        int fallbackChecks = 0;
        int maximumFallbackChecks = 512;
        for (int ring = 1; ring <= maxRing && fallbackChecks < maximumFallbackChecks; ring++) {
            int offset = ring * 16;
            for (int i = -ring; i <= ring && fallbackChecks < maximumFallbackChecks; i++) {
                Location safe = validateColumn(world, worldGuard,
                        (int) Math.floor(centerX) + i * 16, (int) Math.floor(centerZ) - offset);
                fallbackChecks++;
                if (safe != null) return safe;
                if (fallbackChecks >= maximumFallbackChecks) break;
                safe = validateColumn(world, worldGuard,
                        (int) Math.floor(centerX) + i * 16, (int) Math.floor(centerZ) + offset);
                fallbackChecks++;
                if (safe != null) return safe;
            }
            for (int i = -ring + 1; i < ring && fallbackChecks < maximumFallbackChecks; i++) {
                Location safe = validateColumn(world, worldGuard,
                        (int) Math.floor(centerX) - offset, (int) Math.floor(centerZ) + i * 16);
                fallbackChecks++;
                if (safe != null) return safe;
                if (fallbackChecks >= maximumFallbackChecks) break;
                safe = validateColumn(world, worldGuard,
                        (int) Math.floor(centerX) + offset, (int) Math.floor(centerZ) + i * 16);
                fallbackChecks++;
                if (safe != null) return safe;
            }
        }
        return null;
    }

    private static Location validateColumn(World world, WorldGuardHook worldGuard, int x, int z) {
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
}
