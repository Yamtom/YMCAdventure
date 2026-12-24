package me.yamtom.ymcadventure.settlements;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.java.JavaPlugin;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.ResourceEconomy;

/**
 * Поетапний будівельний рушій (за патернами {@code Millénaire ConstructionTask} і {@code Builder}):
 * <ul>
 *   <li>Абсолютні часові затримки між стадіями: {@code 00_ruin -> 01_prep (2–6h) -> 02_building (6–12h) -> 03_complete (12–24h)}</li>
 *   <li>Перевірка видимості через {@link VisibilityGuard}</li>
 *   <li>Захист блоків і контейнерів гравців ({@code preserve_player_blocks})</li>
 *   <li>2-прохідна вставка по {@code blocks_per_tick: 64} із збереженням курсора в SQLite</li>
 * </ul>
 */
public final class ConstructionQueue {

    public static final String[] STAGE_NAMES = {"00_ruin", "01_prep", "02_building", "03_complete"};
    public static final int MAX_FOUNDATION_DEPTH = 12;

    /** Ширина ділянки по осі X з урахуванням повороту структури (90°/270° міняють місцями X і Z). */
    public static int rotatedSizeX(int sizeX, int sizeZ, int rotation) {
        return Math.floorMod(rotation, 180) == 90 ? sizeZ : sizeX;
    }

    /** Довжина ділянки по осі Z з урахуванням повороту структури (90°/270° міняють місцями X і Z). */
    public static int rotatedSizeZ(int sizeX, int sizeZ, int rotation) {
        return Math.floorMod(rotation, 180) == 90 ? sizeX : sizeZ;
    }

    public record FoundationResult(int blocksFilled, int maxDepth) {}

    private static final java.util.Set<String> SOIL_FLOOR_KEYS = java.util.Set.of(
            "coarse_dirt", "dirt", "dirt_path", "farmland", "water",
            "grass_block", "podzol", "rooted_dirt", "mud"
    );

    /**
     * Визначає матеріал підмурку (фундаменту) під підлогою {@code y = 0} залежно від типу підлоги та стадії.
     */
    public static Material foundationMaterial(String floorKey, int stageIndex, int wx, int y, int wz, int depth) {
        String key = floorKey == null ? "" : floorKey;
        int bracket = key.indexOf('[');
        if (bracket != -1) key = key.substring(0, bracket);
        if (key.startsWith("minecraft:")) key = key.substring("minecraft:".length());
        if (SOIL_FLOOR_KEYS.contains(key)) {
            return depth <= 2 ? Material.DIRT : Material.COBBLESTONE;
        }
        if (stageIndex <= 0) {
            return Math.floorMod(wx * 31 + wz * 17 + y * 13, 2) == 0
                    ? Material.MOSSY_COBBLESTONE
                    : Material.COBBLESTONE;
        }
        return Material.COBBLESTONE;
    }

    /**
     * Заповнює порожнини під несучими блоками {@code y = 0} до першого твердого ґрунту
     * (пропускаючи листя, стовбури та рослинність), не глибше за {@link #MAX_FOUNDATION_DEPTH}.
     */
    public FoundationResult buildFoundation(
            World world,
            NbtStructureLoader.StructureData data,
            int ox, int oy, int oz,
            int rotation, int stageIndex
    ) {
        int filled = 0;
        int maxDepth = 0;
        int minY = Math.max(world.getMinHeight(), oy - MAX_FOUNDATION_DEPTH);
        for (NbtStructureLoader.PlacedBlock pb : data.blocks()) {
            if (pb.y() != 0 || "minecraft:air".equals(pb.baseMaterialKey())) continue;
            int[] rot = NbtStructureLoader.rotatePos(pb.x(), pb.z(), data.sizeX(), data.sizeZ(), rotation);
            int wx = ox + rot[0];
            int wz = oz + rot[1];
            for (int y = oy - 1; y >= minY; y--) {
                Block b = world.getBlockAt(wx, y, wz);
                Material t = b.getType();
                if (t.isSolid() && !SettlementLocator.isCanopyOrFoliage(t.getKey().getKey())) {
                    break;
                }
                // Не замуровуємо несолідні предмети гравців під підлогою (таблички, рейки тощо).
                if (config.preservePlayerBlocks() && !t.isAir() && !b.isLiquid()
                        && !SettlementLocator.isCanopyOrFoliage(t.getKey().getKey())) break;
                int depth = oy - y;
                b.setType(foundationMaterial(pb.baseMaterialKey(), stageIndex, wx, y, wz, depth), false);
                filled++;
                if (depth > maxDepth) maxDepth = depth;
            }
        }
        return new FoundationResult(filled, maxDepth);
    }

    private final JavaPlugin plugin;
    private EventConfig config;
    private final PersistenceManager persistence;
    private VisibilityGuard visibilityGuard;
    private final Logger logger;
    private final Map<String, NbtStructureLoader.StructureData> structureCache = new LinkedHashMap<>();
    private final Map<String, ActiveBatch> activeBatches = new LinkedHashMap<>();

    private static final java.util.Set<Material> NATURAL_IGNORED_BLOCKS = java.util.Set.of(
            Material.SHORT_GRASS, Material.TALL_GRASS, Material.SNOW, Material.WATER,
            Material.OAK_LEAVES, Material.BIRCH_LEAVES, Material.SPRUCE_LEAVES,
            Material.DANDELION, Material.POPPY, Material.FERN, Material.DEAD_BUSH,
            Material.VINE, Material.MOSS_CARPET,
            // Смолоскипи ставлять заради світла; через них будівництво не зупиняється
            Material.TORCH, Material.WALL_TORCH
    );

    private record ActiveBatch(
            PersistenceManager.ConstructionRecord record,
            List<NbtStructureLoader.PlacedBlock> orderedBlocks,
            int cursor,
            int sizeX,
            int sizeZ,
            Map<String, String> baseline
    ) {}

    public ConstructionQueue(JavaPlugin plugin, EventConfig config, PersistenceManager persistence, Logger logger) {
        this.plugin = plugin;
        this.config = config;
        this.persistence = persistence;
        this.visibilityGuard = new VisibilityGuard(config.minimumPlayerDistance(), config.requireUntrackedChunks());
        this.logger = logger;
    }

    public void reloadConfig(EventConfig newConfig) {
        this.config = newConfig;
        this.visibilityGuard = new VisibilityGuard(newConfig.minimumPlayerDistance(), newConfig.requireUntrackedChunks());
    }

    public NbtStructureLoader.StructureData loadStructure(String structureType, int stageIndex) throws IOException {
        int clamped = Math.max(0, Math.min(STAGE_NAMES.length - 1, stageIndex));
        String key = structureType + "/" + STAGE_NAMES[clamped];
        NbtStructureLoader.StructureData cached = structureCache.get(key);
        if (cached != null) return cached;

        String resPath = "events/first_settlement/structures/" + key + ".nbt";
        try (InputStream in = plugin.getResource(resPath)) {
            if (in == null) {
                throw new IOException("Не знайдено NBT-ресурс: " + resPath);
            }
            NbtStructureLoader.StructureData data = NbtStructureLoader.load(in);
            structureCache.put(key, data);
            return data;
        }
    }

    /**
     * Запускає самоперевірку всіх 32 {@code .nbt} файлів проти живого реєстру {@link Bukkit#createBlockData(String)}.
     */
    public List<String> verifyAllStructuresLive() {
        List<String> errors = new ArrayList<>();
        int verified = 0;
        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            for (int st = 0; st < STAGE_NAMES.length; st++) {
                String label = plot.structureType() + "/" + STAGE_NAMES[st] + ".nbt";
                try {
                    NbtStructureLoader.StructureData data = loadStructure(plot.structureType(), st);
                    if (data.dataVersion() != 5023) {
                        errors.add(label + ": очікувався DataVersion 5023, отримано " + data.dataVersion());
                    }
                    for (NbtStructureLoader.PlacedBlock b : data.blocks()) {
                        Bukkit.createBlockData(b.blockState());
                    }
                    verified++;
                } catch (Exception e) {
                    errors.add(label + ": " + e.getMessage());
                }
            }
        }
        logger.info("[AdventureEvents] Перевірка NBT: успішно " + verified + "/32, помилок: " + errors.size());
        return errors;
    }

    /**
     * Розраховує випадкову затримку переходу в секундах (за конфігом).
     */
    public static long nextStageDelaySeconds(int targetStage, EventConfig cfg) {
        int minH;
        int maxH;
        if (targetStage <= 1) {
            minH = cfg.ruinToPrepMinH();
            maxH = cfg.ruinToPrepMaxH();
        } else if (targetStage == 2) {
            minH = cfg.prepToBuildingMinH();
            maxH = cfg.prepToBuildingMaxH();
        } else {
            minH = cfg.buildingToCompleteMinH();
            maxH = cfg.buildingToCompleteMaxH();
        }
        int hours = minH >= maxH ? minH : ThreadLocalRandom.current().nextInt(minH, maxH + 1);
        return hours * 3600L;
    }

    /**
     * Планує відновлення споруди (починає зі стану очікування затримки до наступної стадії).
     */
    public void scheduleNextStageIfIdle(String settlementId, String plotId, Map<String, Integer> cost, Instant now) {
        List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(settlementId);
        Optional<PersistenceManager.ConstructionRecord> opt = all.stream()
                .filter(r -> r.projectId().equals(plotId)).findFirst();
        if (opt.isEmpty()) return;
        PersistenceManager.ConstructionRecord rec = opt.get();
        if (rec.stageIndex() >= STAGE_NAMES.length - 1) return;
        if (!"IDLE".equals(rec.state())) return;

        long activeCount = all.stream()
                .filter(r -> "WAITING_DELAY".equals(r.state()) || "WAITING_HIDDEN".equals(r.state()) || "BUILDING".equals(r.state()))
                .count();
        if (activeCount >= config.maxConcurrentProjects()) {
            return;
        }
        // Матеріали списуються один раз, коли стадія стає в чергу
        int nextStage = rec.stageIndex() + 1;
        long nextUtc = now.getEpochSecond() + nextStageDelaySeconds(nextStage, config);
        persistence.transaction(() -> {
            if (spendStorage(settlementId, cost)) {
                persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                        rec.projectId(), rec.settlementId(), rec.structureType(),
                        rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                        rec.stageIndex(), nextStage, "WAITING_DELAY", nextUtc, 0, 0, null
                ));
            }
            return null;
        });
    }

    private boolean spendStorage(String settlementId, Map<String, Integer> cost) {
        if (cost.isEmpty()) return true;
        PersistenceManager.SettlementRecord s = persistence.loadSettlement(settlementId).orElse(null);
        if (s == null) return false;
        Map<String, Integer> storage = JsonMini.readIntMap(s.storageJson());
        if (!ResourceEconomy.canAfford(storage, cost)) return false;
        cost.forEach((k, v) -> storage.merge(k, -v, Integer::sum));
        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                s.settlementId(), s.name(), s.world(), s.centerX(), s.centerY(), s.centerZ(),
                s.discovered(), s.discoveredUtc(), s.discoveredByUuid(),
                JsonMini.toJson(storage), s.phaseProgressJson(), s.unlockedNpcsJson(), s.placedInitial()
        ));
        return true;
    }

    /**
     * Миттєво ставить початковий стан {@code 00_ruin} (викликається під час генерації форпосту поза зором гравців).
     */
    public void placeImmediate(World world, String projectId, String structureType,
                               int originX, int originY, int originZ, int rotation, int stageIndex, Instant now) {
        try {
            NbtStructureLoader.StructureData data = loadStructure(structureType, stageIndex);
            List<NbtStructureLoader.PlacedBlock> ordered = data.orderedForPlacement();
            for (NbtStructureLoader.PlacedBlock pb : ordered) {
                int[] rot = NbtStructureLoader.rotatePos(pb.x(), pb.z(), data.sizeX(), data.sizeZ(), rotation);
                Block block = world.getBlockAt(originX + rot[0], originY + pb.y(), originZ + rot[1]);
                block.setBlockData(Bukkit.createBlockData(pb.blockState()), false);
            }
            buildFoundation(world, data, originX, originY, originZ, rotation, stageIndex);
            int rsx = rotatedSizeX(data.sizeX(), data.sizeZ(), rotation);
            int rsz = rotatedSizeZ(data.sizeX(), data.sizeZ(), rotation);
            saveSnapshot(world, projectId, originX, originY, originZ, rsx, data.sizeY(), rsz, now);
        } catch (Exception e) {
            logger.log(Level.SEVERE, "[ConstructionQueue] Помилка початкової вставки " + structureType, e);
        }
    }

    public void snapshotPlot(World world, String projectId, String structureType,
                             int originX, int originY, int originZ, Instant now) {
        snapshotPlot(world, projectId, structureType, originX, originY, originZ, 0, now);
    }

    public void snapshotPlot(World world, String projectId, String structureType,
                             int originX, int originY, int originZ, int rotation, Instant now) {
        try {
            NbtStructureLoader.StructureData data = loadStructure(structureType, 0);
            int rsx = rotatedSizeX(data.sizeX(), data.sizeZ(), rotation);
            int rsz = rotatedSizeZ(data.sizeX(), data.sizeZ(), rotation);
            saveSnapshot(world, projectId, originX, originY, originZ, rsx, data.sizeY(), rsz, now);
        } catch (Exception e) {
            logger.log(Level.WARNING, "[ConstructionQueue] Не вдалося зберегти baseline резервної ділянки " + projectId, e);
        }
    }

    /**
     * Періодичний тік перевірки черги будівництва.
     */
    public void tick(World world, String settlementId, Instant now) {
        if (world == null) return;
        List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(settlementId);
        long nowUtc = now.getEpochSecond();

        for (PersistenceManager.ConstructionRecord rec : all) {
            if ("BUILDING".equals(rec.state())) {
                // Якщо батч уже виконується по 1-тіковому розкладу — не запускаємо дублікат
                if (!activeBatches.containsKey(rec.projectId())) {
                    processBatchStep(world, rec, now);
                }
                continue;
            }
            if ("PAUSED_CONFLICT".equals(rec.state())) {
                resumeIfCleared(world, rec, now);
                continue;
            }
            if ("WAITING_DELAY".equals(rec.state()) && rec.nextTransitionUtc() != null && nowUtc >= rec.nextTransitionUtc()) {
                persistence.saveConstruction(copyWithState(rec, "WAITING_HIDDEN", nowUtc, null));
                rec = copyWithState(rec, "WAITING_HIDDEN", nowUtc, null);
            }
            if ("WAITING_HIDDEN".equals(rec.state())) {
                if (rec.nextTransitionUtc() != null && nowUtc < rec.nextTransitionUtc()) {
                    continue;
                }
                tryStartBuild(world, rec, now);
            }
        }
    }

    /**
     * Примусовий перехід на одну стадію (адмін-команда `/advadmin construction force-step`).
     */
    public boolean forceStep(World world, String settlementId, String projectId, Instant now) {
        Optional<PersistenceManager.ConstructionRecord> opt = persistence.loadAllConstructions(settlementId)
                .stream().filter(r -> r.projectId().equals(projectId)).findFirst();
        if (opt.isEmpty()) return false;
        PersistenceManager.ConstructionRecord rec = opt.get();
        if (rec.stageIndex() >= STAGE_NAMES.length - 1) return false;
        activeBatches.remove(projectId);
        clearWaiting(rec);
        int nextStage = rec.stageIndex() + 1;
        placeImmediate(world, rec.projectId(), rec.structureType(),
                rec.originX(), rec.originY(), rec.originZ(), rec.rotation(), nextStage, now);
        persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                rec.projectId(), rec.settlementId(), rec.structureType(),
                rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                nextStage, nextStage, "IDLE", null, 0, 0, null
        ));
        return true;
    }

    public boolean resumePaused(String settlementId, String projectId, Instant now) {
        Optional<PersistenceManager.ConstructionRecord> opt = persistence.loadAllConstructions(settlementId)
                .stream().filter(r -> r.projectId().equals(projectId)).findFirst();
        if (opt.isEmpty()) return false;
        PersistenceManager.ConstructionRecord rec = opt.get();
        if (!"PAUSED_CONFLICT".equals(rec.state()) && !"FAILED".equals(rec.state())) return false;
        persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                rec.projectId(), rec.settlementId(), rec.structureType(),
                rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                rec.stageIndex(), rec.targetStage(), "WAITING_HIDDEN", now.getEpochSecond(), 0, 0, null
        ));
        return true;
    }

    /** Знімає паузу, щойно гравці прибрали перешкоду; незавантажені ділянки не чіпає. */
    private void resumeIfCleared(World world, PersistenceManager.ConstructionRecord rec, Instant now) {
        try {
            NbtStructureLoader.StructureData data = loadStructure(rec.structureType(), rec.targetStage());
            int rsx = rotatedSizeX(data.sizeX(), data.sizeZ(), rec.rotation());
            int rsz = rotatedSizeZ(data.sizeX(), data.sizeZ(), rec.rotation());
            for (int x = rec.originX() >> 4; x <= (rec.originX() + rsx - 1) >> 4; x++) {
                for (int z = rec.originZ() >> 4; z <= (rec.originZ() + rsz - 1) >> 4; z++) {
                    if (!world.isChunkLoaded(x, z)) return;
                }
            }
            if (findPlayerConflict(world, rec, data).isEmpty()) {
                persistence.saveConstruction(copyWithState(rec, "WAITING_HIDDEN", now.getEpochSecond(), null));
                logger.info("[ConstructionQueue] Перешкоду прибрано, проєкт '" + rec.projectId() + "' продовжено.");
            }
        } catch (IOException e) {
            logger.log(Level.WARNING, "[ConstructionQueue] Не вдалося перевірити паузу " + rec.projectId(), e);
        }
    }

    private void tryStartBuild(World world, PersistenceManager.ConstructionRecord rec, Instant now) {
        try {
            NbtStructureLoader.StructureData data = loadStructure(rec.structureType(), rec.targetStage());
            int rsx = rotatedSizeX(data.sizeX(), data.sizeZ(), rec.rotation());
            int rsz = rotatedSizeZ(data.sizeX(), data.sizeZ(), rec.rotation());
            if (!visibilityGuard.canModifyPlot(world, rec.originX(), rec.originY(), rec.originZ(), rsx, rsz)
                    && !visibilityGuard.canForcePlot(world, rec.originX(), rec.originZ(), rsx, rsz,
                            waitedSeconds(rec, now))) {
                persistence.saveConstruction(copyWithState(rec, "WAITING_HIDDEN", now.getEpochSecond() + config.retryDelaySeconds(), null));
                return;
            }
            Optional<String> conflict = config.preservePlayerBlocks()
                    ? findPlayerConflict(world, rec, data) : Optional.empty();
            if (conflict.isPresent()) {
                SettlementState.PlotDef plot = SettlementState.BY_ID.get(rec.projectId());
                String where = (plot != null ? plot.displayUk() : rec.projectId()) + " — " + conflict.get();
                persistence.saveConstruction(copyWithState(rec, "PAUSED_CONFLICT", null, where));
                logger.warning("[ConstructionQueue] Проєкт '" + rec.projectId() + "' призупинено: " + where);
                Bukkit.broadcast(Component.text("§6§l[Перше поселення] §eМайстри зупинили роботу: §f" + where
                        + "§e. Приберіть це, і вони продовжать."));
                return;
            }
            clearWaiting(rec);
            List<NbtStructureLoader.PlacedBlock> ordered = data.orderedForPlacement();
            ActiveBatch batch = new ActiveBatch(rec, ordered, 0, data.sizeX(), data.sizeZ(), loadBaseline(rec));
            activeBatches.put(rec.projectId(), batch);
            persistence.saveConstruction(copyWithState(rec, "BUILDING", now.getEpochSecond(), null));
            processBatchStep(world, copyWithState(rec, "BUILDING", now.getEpochSecond(), null), now);
        } catch (Exception e) {
            activeBatches.remove(rec.projectId());
            int fails = rec.failedAttempts() + 1;
            String nextState = fails >= config.maxFailedAttempts() ? "FAILED" : "WAITING_HIDDEN";
            persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                    rec.projectId(), rec.settlementId(), rec.structureType(),
                    rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                    rec.stageIndex(), rec.targetStage(), nextState,
                    now.getEpochSecond() + config.retryDelaySeconds(), rec.stepCursor(), fails, e.getMessage()
            ));
            logger.log(Level.WARNING, "[ConstructionQueue] Помилка старту будівництва " + rec.projectId(), e);
        }
    }

    private void processBatchStep(World world, PersistenceManager.ConstructionRecord rec, Instant now) {
        try {
            ActiveBatch batch = activeBatches.get(rec.projectId());
            if (batch == null) {
                NbtStructureLoader.StructureData data = loadStructure(rec.structureType(), rec.targetStage());
                // SQLite і файл чанка зберігаються незалежно. Повторюємо план з початку:
                // уже записані цільові блоки не чіпаємо, а відсутні після збою відновлюємо.
                batch = new ActiveBatch(rec, data.orderedForPlacement(), 0, data.sizeX(), data.sizeZ(), loadBaseline(rec));
                activeBatches.put(rec.projectId(), batch);
            }
            int cursor = batch.cursor();
            int end = Math.min(batch.orderedBlocks().size(), cursor + config.blocksPerTick());
            if (config.preservePlayerBlocks()) {
                for (int i = cursor; i < end; i++) {
                    var target = batch.orderedBlocks().get(i);
                    int[] rot = NbtStructureLoader.rotatePos(target.x(), target.z(), batch.sizeX(), batch.sizeZ(), rec.rotation());
                    Block block = world.getBlockAt(rec.originX() + rot[0], rec.originY() + target.y(), rec.originZ() + rot[1]);
                    String expected = batch.baseline().get(plotKey(rot[0], target.y(), rot[1]));
                    if (conflicts(block, expected, Bukkit.createBlockData(target.blockState()).getAsString())) {
                        activeBatches.remove(rec.projectId());
                        pauseForConflict(rec, "стороння зміна або речі в контейнері на " + position(block));
                        return;
                    }
                }
            }
            if (cursor == 0) {
                NbtStructureLoader.StructureData data = loadStructure(rec.structureType(), rec.targetStage());
                buildFoundation(world, data, rec.originX(), rec.originY(), rec.originZ(), rec.rotation(), rec.targetStage());
            }
            for (int i = cursor; i < end; i++) {
                var target = batch.orderedBlocks().get(i);
                int[] rot = NbtStructureLoader.rotatePos(target.x(), target.z(), batch.sizeX(), batch.sizeZ(), rec.rotation());
                Block block = world.getBlockAt(rec.originX() + rot[0], rec.originY() + target.y(), rec.originZ() + rot[1]);
                BlockData data = Bukkit.createBlockData(target.blockState());
                if (!block.getBlockData().equals(data)) block.setBlockData(data, false);
            }
            if (end >= batch.orderedBlocks().size()) {
                activeBatches.remove(rec.projectId());
                NbtStructureLoader.StructureData data = loadStructure(rec.structureType(), rec.targetStage());
                buildFoundation(world, data, rec.originX(), rec.originY(), rec.originZ(), rec.rotation(), rec.targetStage());
                int rsx = rotatedSizeX(data.sizeX(), data.sizeZ(), rec.rotation());
                int rsz = rotatedSizeZ(data.sizeX(), data.sizeZ(), rec.rotation());
                String snapshot = captureSnapshot(world, rec.originX(), rec.originY(), rec.originZ(), rsx, data.sizeY(), rsz);
                persistence.transaction(() -> {
                    persistence.savePlotSnapshot(rec.projectId(), snapshot, now.getEpochSecond());
                    persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                            rec.projectId(), rec.settlementId(), rec.structureType(),
                            rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                            rec.targetStage(), rec.targetStage(), "IDLE", null, 0, 0, null
                    ));
                    return null;
                });
                logger.info("[ConstructionQueue] Завершено стадію " + STAGE_NAMES[rec.targetStage()] + " для " + rec.projectId());
            } else {
                PersistenceManager.ConstructionRecord nextRec = new PersistenceManager.ConstructionRecord(
                        rec.projectId(), rec.settlementId(), rec.structureType(),
                        rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                        rec.stageIndex(), rec.targetStage(), "BUILDING", now.getEpochSecond(), end, 0, null
                );
                ActiveBatch nextBatch = new ActiveBatch(nextRec, batch.orderedBlocks(), end, batch.sizeX(), batch.sizeZ(), batch.baseline());
                persistence.saveConstruction(nextRec);
                activeBatches.put(rec.projectId(), nextBatch);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (activeBatches.get(nextRec.projectId()) == nextBatch) {
                        processBatchStep(world, nextRec, Instant.now());
                    }
                }, 1L);
            }
        } catch (Exception e) {
            activeBatches.remove(rec.projectId());
            int fails = rec.failedAttempts() + 1;
            String nextState = fails >= config.maxFailedAttempts() ? "FAILED" : "WAITING_HIDDEN";
            persistence.saveConstruction(new PersistenceManager.ConstructionRecord(
                    rec.projectId(), rec.settlementId(), rec.structureType(),
                    rec.originX(), rec.originY(), rec.originZ(), rec.rotation(),
                    rec.stageIndex(), rec.targetStage(), nextState,
                    now.getEpochSecond() + config.retryDelaySeconds(), rec.stepCursor(), fails, e.getMessage()
            ));
            logger.log(Level.WARNING, "[ConstructionQueue] Збій при розміщенні блоків " + rec.projectId(), e);
        }
    }

    /** @return опис першої перешкоди з координатами */
    private void pauseForConflict(PersistenceManager.ConstructionRecord rec, String problem) {
        persistence.saveConstruction(copyWithState(rec, "PAUSED_CONFLICT", null, problem));
        logger.warning("[ConstructionQueue] Проєкт " + rec.projectId() + " призупинено: " + problem);
        Bukkit.broadcast(Component.text("§6[Перше поселення] §eМайстри зупинили роботу: " + problem));
    }

    private Map<String, String> loadBaseline(PersistenceManager.ConstructionRecord rec) {
        return persistence.loadPlotSnapshot(rec.projectId()).map(JsonMini::readStringMap).orElseGet(Map::of);
    }

    private Optional<String> findPlayerConflict(World world, PersistenceManager.ConstructionRecord rec, NbtStructureLoader.StructureData data) {
        Map<String, String> baseline = loadBaseline(rec);
        for (var target : data.orderedForPlacement()) {
            int[] rot = NbtStructureLoader.rotatePos(target.x(), target.z(), data.sizeX(), data.sizeZ(), rec.rotation());
            Block block = world.getBlockAt(rec.originX() + rot[0], rec.originY() + target.y(), rec.originZ() + rot[1]);
            if (conflicts(block, baseline.get(plotKey(rot[0], target.y(), rot[1])),
                    Bukkit.createBlockData(target.blockState()).getAsString())) {
                return Optional.of("стороння зміна або речі в контейнері на " + position(block));
            }
        }
        return Optional.empty();
    }

    private static String plotKey(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    private boolean conflicts(Block block, String expected, String target) {
        boolean occupied = block.getState() instanceof Container cont && !cont.getInventory().isEmpty();
        return conflictsWithPlan(expected, block.getBlockData().getAsString(), target,
                occupied, NATURAL_IGNORED_BLOCKS.contains(block.getType()));
    }

    static boolean conflictsWithPlan(String expected, String actual, String target, boolean occupied, boolean ignoredGrowth) {
        if (occupied) return true;
        if (target.equals(actual)) return false;
        String actualMaterial = materialKey(actual);
        if (expected == null && AIR_KEYS.contains(actualMaterial)) return false;
        if (expected != null && (expected.startsWith("=")
                ? expected.substring(1).equals(actual) : expected.equals(actualMaterial))) return false;
        String expectedMaterial = expected == null ? null : materialKey(expected.startsWith("=") ? expected.substring(1) : expected);
        return !ignoredGrowth && !SiteSafety.isNaturalChange(expectedMaterial, actualMaterial);
    }

    private static final Set<String> AIR_KEYS = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air");

    private static String materialKey(String data) {
        int bracket = data.indexOf('[');
        return bracket < 0 ? data : data.substring(0, bracket);
    }

    private static String position(Block b) {
        return b.getX() + ", " + b.getY() + ", " + b.getZ();
    }

    private void saveSnapshot(World world, String projectId, int ox, int oy, int oz, int sx, int sy, int sz, Instant now) {
        persistence.savePlotSnapshot(projectId, captureSnapshot(world, ox, oy, oz, sx, sy, sz), now.getEpochSecond());
    }

    private String captureSnapshot(World world, int ox, int oy, int oz, int sx, int sy, int sz) {
        Map<String, String> snap = new LinkedHashMap<>();
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    Block b = world.getBlockAt(ox + x, oy + y, oz + z);
                    if (!b.getType().isAir()) {
                        snap.put(plotKey(x, y, z), "=" + b.getBlockData().getAsString());
                    }
                }
            }
        }
        return JsonMini.toJson(snap);
    }

    private static final String WAIT_PREFIX = "wait:";

    /** Скільки стадія вже чекає на тишу; відлік зберігається в базі, тож переживає перезапуск. */
    private long waitedSeconds(PersistenceManager.ConstructionRecord rec, Instant now) {
        PersistenceManager.SettlementRecord s = persistence.loadSettlement(rec.settlementId()).orElse(null);
        if (s == null) return 0;
        Map<String, Integer> progress = JsonMini.readIntMap(s.phaseProgressJson());
        Integer since = progress.get(WAIT_PREFIX + rec.projectId());
        if (since != null) return now.getEpochSecond() - since;
        progress.put(WAIT_PREFIX + rec.projectId(), (int) now.getEpochSecond());
        saveProgress(s, progress);
        return 0;
    }

    private void clearWaiting(PersistenceManager.ConstructionRecord rec) {
        PersistenceManager.SettlementRecord s = persistence.loadSettlement(rec.settlementId()).orElse(null);
        if (s == null) return;
        Map<String, Integer> progress = JsonMini.readIntMap(s.phaseProgressJson());
        if (progress.remove(WAIT_PREFIX + rec.projectId()) != null) saveProgress(s, progress);
    }

    private void saveProgress(PersistenceManager.SettlementRecord s, Map<String, Integer> progress) {
        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                s.settlementId(), s.name(), s.world(), s.centerX(), s.centerY(), s.centerZ(),
                s.discovered(), s.discoveredUtc(), s.discoveredByUuid(),
                s.storageJson(), JsonMini.toJson(progress), s.unlockedNpcsJson(), s.placedInitial()
        ));
    }

    private static PersistenceManager.ConstructionRecord copyWithState(
            PersistenceManager.ConstructionRecord r, String state, Long nextUtc, String err) {
        return new PersistenceManager.ConstructionRecord(
                r.projectId(), r.settlementId(), r.structureType(),
                r.originX(), r.originY(), r.originZ(), r.rotation(),
                r.stageIndex(), r.targetStage(), state, nextUtc, r.stepCursor(), r.failedAttempts(), err
        );
    }

    public static int stageCount() {
        return STAGE_NAMES.length;
    }
}
