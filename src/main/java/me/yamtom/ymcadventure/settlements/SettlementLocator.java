package me.yamtom.ymcadventure.settlements;

import java.time.Instant;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.PersistenceManager;

/**
 * Пошук безпечного місця для початкового форпосту строго в межах {@code WorldBorder}
 * і розміщення руїн ({@code 00_ruin}) + зарослих стежок.
 */
public final class SettlementLocator {

    private EventConfig config;
    private final PersistenceManager persistence;
    private final ConstructionQueue queue;
    private final Logger logger;

    public SettlementLocator(EventConfig config, PersistenceManager persistence, ConstructionQueue queue, Logger logger) {
        this.config = config;
        this.persistence = persistence;
        this.queue = queue;
        this.logger = logger;
    }

    public void reloadConfig(EventConfig newConfig) {
        this.config = newConfig;
    }

    public int[] locateBestCenter(World world) {
        double halfBorder = world.getWorldBorder().getSize() / 2.0;
        int maxAllowed = (int) Math.max(config.locateMinRadius(),
                Math.min(config.locateMaxRadius(), halfBorder - config.borderSafetyMargin()));

        int bestX = 240;
        int bestZ = 180;
        int bestScore = Integer.MAX_VALUE;

        // Детермінований скан 16 напрямків на кількох радіусах
        for (int r = config.locateMinRadius(); r <= maxAllowed; r += 80) {
            for (int deg = 0; deg < 360; deg += 30) {
                double rad = Math.toRadians(deg);
                int cx = (int) Math.round(Math.cos(rad) * r);
                int cz = (int) Math.round(Math.sin(rad) * r);
                int centerY = world.getHighestBlockYAt(cx, cz);
                if (centerY < 62 || centerY > 118) continue;

                Block top = world.getBlockAt(cx, centerY, cz);
                if (top.isLiquid() || top.getType() == Material.ICE || top.getType() == Material.LAVA) continue;

                int minY = centerY;
                int maxY = centerY;
                int liquids = 0;
                for (int dx = -24; dx <= 24; dx += 12) {
                    for (int dz = -24; dz <= 24; dz += 12) {
                        int y = world.getHighestBlockYAt(cx + dx, cz + dz);
                        minY = Math.min(minY, y);
                        maxY = Math.max(maxY, y);
                        if (world.getBlockAt(cx + dx, y, cz + dz).isLiquid()) liquids++;
                    }
                }
                int variance = maxY - minY;
                int score = variance * 4 + liquids * 6 + Math.abs(centerY - 72);
                if (score < bestScore) {
                    bestScore = score;
                    bestX = cx;
                    bestZ = cz;
                }
            }
        }
        int bestY = world.getHighestBlockYAt(bestX, bestZ);
        return new int[]{bestX, bestY, bestZ};
    }

    /**
     * Закладає початковий стан форпосту (4 зруйновані будівлі + криниця + підготовка 3 резервних ділянок)
     * та створює записи в {@code construction_queue}.
     */
    public void initializeOutpost(World world, String settlementId, int cx, int cy, int cz, Instant now) {
        logger.info("[SettlementLocator] Ініціалізація форпосту '" + settlementId + "' на (" + cx + ", " + cy + ", " + cz + ")");

        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            int ox = cx + plot.dx();
            int oz = cz + plot.dz();
            int oy = Math.max(cy - 2, Math.min(cy + 3, world.getHighestBlockYAt(ox + 3, oz + 3)));

            if (plot.ruinOnStart()) {
                queue.placeImmediate(world, plot.id(), plot.structureType(), ox, oy, oz, plot.rotation(), 0, now);
            } else {
                queue.snapshotPlot(world, plot.id(), plot.structureType(), ox, oy, oz, now);
            }
            persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                    plot.id(), settlementId, plot.structureType(),
                    ox, oy, oz, plot.rotation(),
                    0, 0, "IDLE", null, 0, 0, null
            ));
        }

        // Зарослі гравійно-земляні стежки до криниці
        for (int i = -18; i <= 18; i++) {
            placePathDot(world, cx + i, cz);
            placePathDot(world, cx, cz + i);
        }

        PersistenceManager.SettlementRecord cur = persistence.loadSettlement(settlementId).orElse(
                new PersistenceManager.SettlementRecord(settlementId, null, world.getName(),
                        cx, cy, cz, false, null, null, "{}", "{}", "[]", true)
        );
        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                settlementId, cur.name(), world.getName(), cx, cy, cz,
                cur.discovered(), cur.discoveredUtc(), cur.discoveredByUuid(),
                cur.storageJson(), cur.phaseProgressJson(), cur.unlockedNpcsJson(), true
        ));
    }

    private void placePathDot(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z);
        Block b = world.getBlockAt(x, y, z);
        if (b.getType() == Material.GRASS_BLOCK || b.getType() == Material.DIRT || b.getType() == Material.PODZOL) {
            int hash = Math.abs((x * 31 + z * 17) % 5);
            b.setType(hash == 0 ? Material.GRAVEL : (hash < 3 ? Material.COARSE_DIRT : Material.DIRT_PATH), false);
        }
    }

    public List<SettlementState.PlotDef> plan() {
        return SettlementState.GENERAL_PLAN;
    }
}
