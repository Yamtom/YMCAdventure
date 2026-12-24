package me.yamtom.ymcadventure.settlements;

import java.util.List;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Перевірка «невидимості» будівельного майданчика: жоден гравець не має бачити,
 * як споруда раптово змінюється перед очима.
 */
public final class VisibilityGuard {

    private final double minDistance;
    private final boolean requireUntrackedChunks;

    public VisibilityGuard(double minDistance, boolean requireUntrackedChunks) {
        this.minDistance = minDistance;
        this.requireUntrackedChunks = requireUntrackedChunks;
    }

    /**
     * Чиста логічна перевірка (для unit-тестів без Paper Runtime).
     */
    public boolean canModify(List<Double> playerDistances, boolean anyChunkTracked, int viewDistanceBlocks) {
        double required = requireUntrackedChunks
                ? Math.max(minDistance, viewDistanceBlocks + 32.0)
                : minDistance;
        for (double dist : playerDistances) {
            if (dist < required) {
                return false;
            }
        }
        return !(requireUntrackedChunks && anyChunkTracked);
    }

    /** Після доби очікування стадія ставиться навіть на очах, якщо ніхто не стоїть ближче цього. */
    public static final double FORCED_DISTANCE = 48.0;
    public static final long MAX_WAIT_SECONDS = 24 * 3600L;

    public static boolean canForce(List<Double> playerDistances, long waitedSeconds) {
        return waitedSeconds >= MAX_WAIT_SECONDS
                && playerDistances.stream().allMatch(d -> d >= FORCED_DISTANCE);
    }

    public boolean canForcePlot(World world, int originX, int originZ, int sizeX, int sizeZ, long waitedSeconds) {
        double centerX = originX + sizeX / 2.0;
        double centerZ = originZ + sizeZ / 2.0;
        return canForce(world.getPlayers().stream()
                .map(p -> Math.hypot(p.getLocation().getX() - centerX, p.getLocation().getZ() - centerZ))
                .toList(), waitedSeconds);
    }

    public boolean canModifyPlot(World world, int originX, int originY, int originZ, int sizeX, int sizeZ) {
        double centerX = originX + sizeX / 2.0;
        double centerZ = originZ + sizeZ / 2.0;
        int viewBlocks = world.getViewDistance() * 16;
        double required = requireUntrackedChunks
                ? Math.max(minDistance, viewBlocks + 32.0)
                : minDistance;

        for (Player p : world.getPlayers()) {
            Location loc = p.getLocation();
            double dx = loc.getX() - centerX;
            double dz = loc.getZ() - centerZ;
            if (dx * dx + dz * dz < required * required) {
                return false;
            }
        }

        if (requireUntrackedChunks) {
            int minCx = originX >> 4;
            int maxCx = (originX + sizeX - 1) >> 4;
            int minCz = originZ >> 4;
            int maxCz = (originZ + sizeZ - 1) >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    if (world.isChunkLoaded(cx, cz)) {
                        Chunk chunk = world.getChunkAt(cx, cz);
                        if (!chunk.getPlayersSeeingChunk().isEmpty()) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }
}
