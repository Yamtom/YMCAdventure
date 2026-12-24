package me.yamtom.ymcadventure.settlements;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.plugin.java.JavaPlugin;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.hooks.CoreProtectHook;

/**
 * Пошук безпечного місця для початкового форпосту строго в межах {@code WorldBorder}
 * і розміщення руїн ({@code 00_ruin}) + зарослих стежок.
 * Підтримує асинхронне підвантаження чанків і радіусний CoreProtect-запит без блокування основного тіку.
 */
public final class SettlementLocator {
    public static final String CHUNK_LOAD_FAILED = "не вдалося завантажити чанки ділянки";

    public static CompletableFuture<Chunk> requestChunk(World world, int x, int z) {
        try {
            return world.getChunkAtAsync(x, z).thenApply(java.util.Objects::requireNonNull);
        } catch (RuntimeException error) {
            return CompletableFuture.failedFuture(error);
        }
    }

    public static void finishChunkLoad(CompletableFuture<?> future, Executor mainThread, Consumer<Throwable> completed) {
        future.copy().orTimeout(30, TimeUnit.SECONDS).whenComplete((ignored, failure) ->
                mainThread.execute(() -> completed.accept(failure)));
    }

    public static Executor onMainThread(JavaPlugin plugin) {
        return task -> {
            if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, () -> {
                if (plugin.isEnabled()) task.run();
            });
        };
    }


    private static final Set<String> CANOPY_EXACT = Set.of(
            "mangrove_roots", "muddy_mangrove_roots", "bamboo", "bamboo_sapling",
            "azalea", "flowering_azalea", "bee_nest", "vine", "cave_vines", "cave_vines_plant",
            "moss_carpet", "snow", "short_grass", "tall_grass", "fern", "large_fern",
            "dead_bush", "bush", "leaf_litter", "wildflowers",
            "brown_mushroom_block", "red_mushroom_block", "mushroom_stem",
            "sugar_cane", "cactus", "hanging_roots", "pale_hanging_moss",
            "pink_petals", "lily_pad", "glow_lichen", "sculk_vein", "cobweb"
    );

    /**
     * Повертає {@code true} для листя, стовбурів, гілля, грибних блоків, снігового шару
     * та рослинності, які не мають вважатися поверхнею ґрунту при розміщенні споруд.
     */
    public static boolean isCanopyOrFoliage(String key) {
        if (key == null || key.isEmpty()) return false;
        if (CANOPY_EXACT.contains(key)) return true;
        return key.endsWith("_leaves")
                || key.endsWith("_log")
                || key.endsWith("_wood")
                || key.endsWith("_hyphae")
                || key.endsWith("_stem")
                || key.endsWith("_sapling")
                || key.contains("mushroom");
    }

    /**
     * Визначає реальну висоту ґрунту (або рідини), пропускаючи крони дерев, стовбури та рослинність.
     */
    public static int groundY(World world, int x, int z) {
        int minY = world.getMinHeight();
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        while (y > minY) {
            Block b = world.getBlockAt(x, y, z);
            Material type = b.getType();
            if (type.isAir() || (!type.isSolid() && !b.isLiquid()) || isCanopyOrFoliage(type.getKey().getKey())) {
                y--;
                continue;
            }
            return y;
        }
        return minY;
    }

    private EventConfig config;
    private final PersistenceManager persistence;
    private final ConstructionQueue queue;
    private final CoreProtectHook coreProtect;
    private final Logger logger;

    private static final int PLOT_MARGIN = 2;
    private static final int HISTORY_SECONDS = 180 * 86400;
    private static final int COREPROTECT_PLOT_RADIUS = 44;

    public SettlementLocator(EventConfig config, PersistenceManager persistence, ConstructionQueue queue,
                             CoreProtectHook coreProtect, Logger logger) {
        this.config = config;
        this.persistence = persistence;
        this.queue = queue;
        this.coreProtect = coreProtect;
        this.logger = logger;
    }

    public void reloadConfig(EventConfig newConfig) {
        this.config = newConfig;
    }

    /** @return список детермінованих точок сканування {@code {cx, cz}} усередині {@code WorldBorder}. */
    private List<int[]> candidatePoints(World world) {
        double halfBorder = world.getWorldBorder().getSize() / 2.0;
        int maxAllowed = (int) Math.max(config.locateMinRadius(),
                Math.min(config.locateMaxRadius(), halfBorder - config.borderSafetyMargin()));
        List<int[]> points = new ArrayList<>();
        for (int r = config.locateMinRadius(); r <= maxAllowed; r += 80) {
            for (int deg = 0; deg < 360; deg += 30) {
                double rad = Math.toRadians(deg);
                int cx = (int) Math.round(Math.cos(rad) * r);
                int cz = (int) Math.round(Math.sin(rad) * r);
                points.add(new int[]{cx, cz});
            }
        }
        return points;
    }

    /** Асинхронний пошук найкращої рівної точки без слідів гравців (не блокує Paper Watchdog). */
    public void locateBestCenterAsync(JavaPlugin plugin, World world, Consumer<int[]> callback) {
        locateBestCenterAsync(plugin, world, callback, () -> callback.accept(null));
    }

    public void locateBestCenterAsync(JavaPlugin plugin, World world, Consumer<int[]> callback, Runnable onTemporaryFailure) {
        AtomicBoolean incomplete = new AtomicBoolean();
        List<int[]> points = candidatePoints(world);
        List<int[]> scored = new ArrayList<>(); // {score, cx, cz}
        scorePointRecursive(plugin, world, points, 0, scored, incomplete, () -> {
            scored.sort(Comparator.comparingInt(c -> c[0]));
            verifyCandidateRecursive(plugin, world, scored, 0, incomplete, candidate -> {
                if (candidate == null && incomplete.get()) onTemporaryFailure.run();
                else callback.accept(candidate);
            });
        });
    }

    private void scorePointRecursive(
            JavaPlugin plugin,
            World world,
            List<int[]> points,
            int index,
            List<int[]> scored,
            AtomicBoolean incomplete,
            Runnable onDone
    ) {
        if (!plugin.isEnabled()) return;
        if (index >= points.size()) {
            onDone.run();
            return;
        }
        int cx = points.get(index)[0];
        int cz = points.get(index)[1];
        Set<Long> chunkKeys = new LinkedHashSet<>();
        for (int dx = -24; dx <= 24; dx += 12) {
            for (int dz = -24; dz <= 24; dz += 12) {
                chunkKeys.add(chunkKey((cx + dx) >> 4, (cz + dz) >> 4));
            }
        }
        loadChunksAsync(plugin, world, chunkKeys, () -> {
            int centerY = groundY(world, cx, cz);
            if (centerY >= 62 && centerY <= 118) {
                Block top = world.getBlockAt(cx, centerY, cz);
                if (!top.isLiquid() && top.getType() != Material.ICE && top.getType() != Material.LAVA) {
                    int minY = centerY;
                    int maxY = centerY;
                    int liquids = 0;
                    for (int dx = -24; dx <= 24; dx += 12) {
                        for (int dz = -24; dz <= 24; dz += 12) {
                            int y = groundY(world, cx + dx, cz + dz);
                            minY = Math.min(minY, y);
                            maxY = Math.max(maxY, y);
                            if (world.getBlockAt(cx + dx, y, cz + dz).isLiquid()) liquids++;
                        }
                    }
                    int score = (maxY - minY) * 4 + liquids * 6 + Math.abs(centerY - 72);
                    scored.add(new int[]{score, cx, cz});
                }
            }
            // Відпускаємо тік перед наступною точкою
            Bukkit.getScheduler().runTask(plugin, () ->
                    scorePointRecursive(plugin, world, points, index + 1, scored, incomplete, onDone));
        }, () -> {
            incomplete.set(true);
            scorePointRecursive(plugin, world, points, index + 1, scored, incomplete, onDone);
        });
    }

    private void verifyCandidateRecursive(
            JavaPlugin plugin,
            World world,
            List<int[]> scored,
            int index,
            AtomicBoolean incomplete,
            Consumer<int[]> callback
    ) {
        if (!plugin.isEnabled()) return;
        if (index >= scored.size()) {
            callback.accept(null);
            return;
        }
        int cx = scored.get(index)[1];
        int cz = scored.get(index)[2];
        finishChunkLoad(requestChunk(world, cx >> 4, cz >> 4), onMainThread(plugin), error -> {
            if (error != null) {
                incomplete.set(true);
                logger.warning("[SettlementLocator] Пропускаю ділянку " + cx + ", " + cz + ": " + error);
                verifyCandidateRecursive(plugin, world, scored, index + 1, incomplete, callback);
                return;
            }
            int cy = groundY(world, cx, cz);
            findConflictAsync(plugin, world, cx, cy, cz, conflict -> {
                if (conflict.isEmpty()) {
                    callback.accept(new int[]{cx, cy, cz});
                } else {
                    if (CHUNK_LOAD_FAILED.equals(conflict.get())) incomplete.set(true);
                    verifyCandidateRecursive(plugin, world, scored, index + 1, incomplete, callback);
                }
            });
        });
    }

    /** Синхронний варіант (залишено для сумісності/утиліт; уникайте виклику на великому негенерованому світі). */
    public int[] locateBestCenter(World world) {
        List<int[]> candidates = new ArrayList<>();
        for (int[] p : candidatePoints(world)) {
            int cx = p[0];
            int cz = p[1];
            int centerY = groundY(world, cx, cz);
            if (centerY < 62 || centerY > 118) continue;
            Block top = world.getBlockAt(cx, centerY, cz);
            if (top.isLiquid() || top.getType() == Material.ICE || top.getType() == Material.LAVA) continue;
            int minY = centerY;
            int maxY = centerY;
            int liquids = 0;
            for (int dx = -24; dx <= 24; dx += 12) {
                for (int dz = -24; dz <= 24; dz += 12) {
                    int y = groundY(world, cx + dx, cz + dz);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                    if (world.getBlockAt(cx + dx, y, cz + dz).isLiquid()) liquids++;
                }
            }
            int score = (maxY - minY) * 4 + liquids * 6 + Math.abs(centerY - 72);
            candidates.add(new int[]{score, cx, cz});
        }
        candidates.sort(Comparator.comparingInt(c -> c[0]));
        for (int[] c : candidates) {
            int y = groundY(world, c[1], c[2]);
            if (findConflict(world, c[1], y, c[2]).isEmpty()) {
                return new int[]{c[1], y, c[2]};
            }
        }
        return null;
    }

    /** Швидка перевірка лише блоків (контейнери, {@link SiteSafety#isManMade}) без запиту до CoreProtect. */
    public Optional<String> findBlockConflict(World world, int cx, int cy, int cz) {
        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            NbtStructureLoader.StructureData data;
            try {
                data = queue.loadStructure(plot.structureType(), ConstructionQueue.stageCount() - 1);
            } catch (IOException e) {
                return Optional.of("не вдалося прочитати структуру " + plot.structureType());
            }
            int side = Math.max(data.sizeX(), data.sizeZ());
            int ox = cx + plot.dx();
            int oz = cz + plot.dz();
            int oy = plotY(world, cy, ox, oz, data.sizeX(), data.sizeZ());
            for (int x = ox - PLOT_MARGIN; x < ox + side + PLOT_MARGIN; x++) {
                for (int z = oz - PLOT_MARGIN; z < oz + side + PLOT_MARGIN; z++) {
                    int surface = world.getHighestBlockYAt(x, z);
                    int top = Math.max(oy + data.sizeY(), surface);
                    for (int y = oy - PLOT_MARGIN; y <= top; y++) {
                        Block b = world.getBlockAt(x, y, z);
                        Material type = b.getType();
                        if (type.isAir()) continue;
                        boolean tile = type != Material.BEE_NEST && b.getState() instanceof TileState;
                        if (tile || SiteSafety.isManMade(type.getKey().getKey())) {
                            return Optional.of("ділянка «" + plot.displayUk() + "»: " + type.getKey().getKey()
                                    + " на " + x + ", " + y + ", " + z);
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** Синхронна перевірка конфлікту (блоки + один радіусний запит до CoreProtect). */
    public Optional<String> findConflict(World world, int cx, int cy, int cz) {
        Optional<String> blockConflict = findBlockConflict(world, cx, cy, cz);
        if (blockConflict.isPresent()) return blockConflict;
        return coreProtect.findPlayerEditInRadius(
                new Location(world, cx, cy, cz), COREPROTECT_PLOT_RADIUS, HISTORY_SECONDS);
    }

    /** Асинхронна перевірка конфлікту: async-підвантаження чанків → швидкий скан блоків → async CoreProtect. */
    public void findConflictAsync(
            JavaPlugin plugin,
            World world,
            int cx,
            int cy,
            int cz,
            Consumer<Optional<String>> callback
    ) {
        Set<Long> chunkKeys = new LinkedHashSet<>();
        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            NbtStructureLoader.StructureData data;
            try {
                data = queue.loadStructure(plot.structureType(), ConstructionQueue.stageCount() - 1);
            } catch (IOException e) {
                callback.accept(Optional.of("не вдалося прочитати структуру " + plot.structureType()));
                return;
            }
            int side = Math.max(data.sizeX(), data.sizeZ());
            int minX = cx + plot.dx() - PLOT_MARGIN;
            int maxX = cx + plot.dx() + side + PLOT_MARGIN;
            int minZ = cz + plot.dz() - PLOT_MARGIN;
            int maxZ = cz + plot.dz() + side + PLOT_MARGIN;
            for (int chX = minX >> 4; chX <= maxX >> 4; chX++) {
                for (int chZ = minZ >> 4; chZ <= maxZ >> 4; chZ++) {
                    chunkKeys.add(chunkKey(chX, chZ));
                }
            }
        }
        loadChunksAsync(plugin, world, chunkKeys, () -> {
            Optional<String> blockConflict = findBlockConflict(world, cx, cy, cz);
            if (blockConflict.isPresent() || !coreProtect.isAvailable()) {
                callback.accept(blockConflict);
                return;
            }
            Location centerLoc = new Location(world, cx, cy, cz);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Optional<String> cpConflict = coreProtect.findPlayerEditInRadius(
                        centerLoc, COREPROTECT_PLOT_RADIUS, HISTORY_SECONDS);
                if (!plugin.isEnabled()) return;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (plugin.isEnabled()) callback.accept(cpConflict);
                });
            });
        }, () -> callback.accept(Optional.of(CHUNK_LOAD_FAILED)));
    }

    private void loadChunksAsync(JavaPlugin plugin, World world, Set<Long> chunkKeys, Runnable onMain, Runnable onFailure) {
        if (chunkKeys.isEmpty()) {
            onMain.run();
            return;
        }
        List<CompletableFuture<Chunk>> futures = new ArrayList<>(chunkKeys.size());
        for (long key : chunkKeys) {
            int chX = (int) (key >> 32);
            int chZ = (int) key;
            futures.add(requestChunk(world, chX, chZ));
        }
        finishChunkLoad(CompletableFuture.allOf(futures.toArray(CompletableFuture<?>[]::new)), onMainThread(plugin), error -> {
            if (error == null) {
                onMain.run();
            } else {
                logger.warning("[SettlementLocator] " + CHUNK_LOAD_FAILED + ": " + error);
                onFailure.run();
            }
        });
    }

    private static long chunkKey(int chX, int chZ) {
        return (((long) chX) << 32) | (chZ & 0xFFFFFFFFL);
    }

    /**
     * Обчислює медіанну висоту рельєфу ділянки, затиснуту в межах {@code [centerY - 5, centerY + 5]}.
     */
    public static int medianHeight(int[] heights, int centerY) {
        if (heights == null || heights.length == 0) return centerY;
        int[] copy = Arrays.copyOf(heights, heights.length);
        Arrays.sort(copy);
        int med = copy[copy.length / 2];
        return Math.max(centerY - 5, Math.min(centerY + 5, med));
    }

    private static int plotY(World world, int cy, int ox, int oz, int sizeX, int sizeZ) {
        int minX = sizeX > 2 ? ox + 1 : ox;
        int maxX = sizeX > 2 ? ox + sizeX - 2 : ox + Math.max(0, sizeX - 1);
        int minZ = sizeZ > 2 ? oz + 1 : oz;
        int maxZ = sizeZ > 2 ? oz + sizeZ - 2 : oz + Math.max(0, sizeZ - 1);
        int count = (maxX - minX + 1) * (maxZ - minZ + 1);
        int[] samples = new int[count];
        int i = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                samples[i++] = groundY(world, x, z);
            }
        }
        return medianHeight(samples, cy);
    }

    /**
     * Підводить фундамент під усі вже розміщені споруди поселення та перераховує {@code originY}
     * для ще порожніх резервних ділянок за медіаною реального рельєфу.
     */
    public List<String> fixFoundations(World world, String settlementId, Instant now) {
        List<String> report = new ArrayList<>();
        Optional<PersistenceManager.SettlementRecord> setOpt = persistence.loadSettlement(settlementId);
        if (setOpt.isEmpty() || setOpt.get().centerY() == null) {
            report.add("Поселення '" + settlementId + "' ще не ініціалізовано.");
            return report;
        }
        int centerY = setOpt.get().centerY();
        List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(settlementId);
        for (PersistenceManager.ConstructionRecord rec : all) {
            try {
                NbtStructureLoader.StructureData data = queue.loadStructure(rec.structureType(), rec.stageIndex());
                SettlementState.PlotDef plot = SettlementState.BY_ID.get(rec.projectId());
                boolean placed = (plot != null && plot.ruinOnStart()) || rec.stageIndex() > 0;
                if (placed) {
                    ConstructionQueue.FoundationResult res = queue.buildFoundation(
                            world, data, rec.originX(), rec.originY(), rec.originZ(), rec.rotation(), rec.stageIndex());
                    report.add(rec.projectId() + " (" + rec.originX() + ", " + rec.originY() + ", " + rec.originZ()
                            + "): заповнено " + res.blocksFilled() + " бл., макс. глибина " + res.maxDepth());
                } else {
                    int rsx = ConstructionQueue.rotatedSizeX(data.sizeX(), data.sizeZ(), rec.rotation());
                    int rsz = ConstructionQueue.rotatedSizeZ(data.sizeX(), data.sizeZ(), rec.rotation());
                    int newY = plotY(world, centerY, rec.originX(), rec.originZ(), rsx, rsz);
                    if (newY != rec.originY()) {
                        persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                                rec.projectId(), rec.settlementId(), rec.structureType(),
                                rec.originX(), newY, rec.originZ(), rec.rotation(),
                                rec.stageIndex(), rec.targetStage(), rec.state(),
                                rec.nextTransitionUtc(), rec.stepCursor(), rec.failedAttempts(), rec.lastError()
                        ));
                        queue.snapshotPlot(world, rec.projectId(), rec.structureType(),
                                rec.originX(), newY, rec.originZ(), rec.rotation(), now);
                    }
                    report.add(rec.projectId() + " [резерв]: Y=" + rec.originY() + " -> " + newY);
                }
            } catch (IOException e) {
                report.add(rec.projectId() + ": ПОМИЛКА — " + e.getMessage());
            }
        }
        return report;
    }

    /**
     * Закладає початковий стан форпосту (4 зруйновані будівлі + криниця + підготовка 3 резервних ділянок)
     * та створює записи в {@code construction_queue}.
     */
    public void initializeOutpost(World world, String settlementId, int cx, int cy, int cz, Instant now) {
        logger.info("[SettlementLocator] Ініціалізація форпосту '" + settlementId + "' на (" + cx + ", " + cy + ", " + cz + ")");

        // Зарослі гравійно-земляні стежки до криниці
        // Прокладаємо ДО знімків ділянок: стежка заходить на ратушу й ферму, і інакше
        // перевірка блоків гравців назавжди призупинила б їхнє будівництво
        for (int i = -18; i <= 18; i++) {
            placePathDot(world, cx + i, cz);
            placePathDot(world, cx, cz + i);
        }

        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            int ox = cx + plot.dx();
            int oz = cz + plot.dz();
            int sx = 9;
            int sz = 9;
            try {
                NbtStructureLoader.StructureData data = queue.loadStructure(plot.structureType(), 0);
                sx = data.sizeX();
                sz = data.sizeZ();
            } catch (IOException ignored) {
                // fallback 9x9
            }
            int rsx = ConstructionQueue.rotatedSizeX(sx, sz, plot.rotation());
            int rsz = ConstructionQueue.rotatedSizeZ(sx, sz, plot.rotation());
            int oy = plotY(world, cy, ox, oz, rsx, rsz);

            if (plot.ruinOnStart()) {
                queue.placeImmediate(world, plot.id(), plot.structureType(), ox, oy, oz, plot.rotation(), 0, now);
            } else {
                queue.snapshotPlot(world, plot.id(), plot.structureType(), ox, oy, oz, plot.rotation(), now);
            }
            persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                    plot.id(), settlementId, plot.structureType(),
                    ox, oy, oz, plot.rotation(),
                    0, 0, "IDLE", null, 0, 0, null
            ));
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
        int y = groundY(world, x, z);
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
