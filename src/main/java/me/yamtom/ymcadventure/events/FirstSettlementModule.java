package me.yamtom.ymcadventure.events;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;
import org.bukkit.inventory.ItemStack;
import me.yamtom.ymcadventure.settlements.SiteSafety;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import me.yamtom.ymcadventure.contracts.ContractDef;
import me.yamtom.ymcadventure.contracts.ContractGui;
import me.yamtom.ymcadventure.contracts.ContractManager;
import me.yamtom.ymcadventure.contracts.DeliveryManager;
import me.yamtom.ymcadventure.contracts.RewardManager;
import me.yamtom.ymcadventure.core.ActivityScaler;
import me.yamtom.ymcadventure.core.EpilogueTransition;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.EventLifecycleState;
import me.yamtom.ymcadventure.core.EventManager;
import me.yamtom.ymcadventure.core.EventModule;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.PhaseDef;
import me.yamtom.ymcadventure.core.PhaseManager;
import me.yamtom.ymcadventure.core.ResourceEconomy;
import me.yamtom.ymcadventure.hooks.BlueMapHook;
import me.yamtom.ymcadventure.hooks.CoreProtectHook;
import me.yamtom.ymcadventure.npcs.DialogueManager;
import me.yamtom.ymcadventure.npcs.NPCManager;
import me.yamtom.ymcadventure.settlements.ConstructionQueue;
import me.yamtom.ymcadventure.settlements.SettlementLocator;
import me.yamtom.ymcadventure.settlements.SettlementState;

/**
 * Сабмод події <b>The First Settlement</b> (25.12.2026 – 03.02.2027, Europe/Kyiv).
 * Реалізує повний життєвий цикл прологу до майбутнього Living Settlements:
 * відкриття руїн, 5+1 етапів, адаптивне масштабування, 17 контрактів, 3 сюжетні квести,
 * 6 ванільних NPC, відкладене будівництво 8 споруд та постійний фінальний хаб.
 */
public final class FirstSettlementModule implements EventModule, Listener {

    private final JavaPlugin plugin;
    private final PersistenceManager persistence;
    private final EventManager eventManager;
    private final BlueMapHook blueMapHook;
    private final CoreProtectHook coreProtectHook;
    private final Logger logger;

    private EventConfig config;
    private PhaseManager phaseManager;
    private ActivityScaler scaler;
    private ContractManager contractManager;
    private RewardManager rewardManager;
    private DeliveryManager deliveryManager;
    private ContractGui contractGui;
    private DialogueManager dialogueManager;
    private NPCManager npcManager;
    private ConstructionQueue constructionQueue;
    private SettlementLocator locator;

    /** Клік підставляє команду в чат (Java); на Bedrock лишається звичайний текст. */
    private static final Component VOTE_INVITE = Component.text(
                    "§6§l[Перше поселення] §eДо 3 лютого назвіть поселення: §f/fs vote <назва>")
            .clickEvent(ClickEvent.suggestCommand("/fs vote "));

    private static final Map<String, String> RESOURCE_NAMES_UK = Map.of(
            "timber", "деревини", "stone", "каменю", "food", "їжі",
            "iron", "заліза", "wool", "вовни", "coal", "вугілля");

    private boolean markerSynced = false;
    private boolean outpostBlocked = false;
    private Instant nextOutpostAttempt = Instant.EPOCH;
    private volatile boolean locatingOutpost = false;

    private volatile EventLifecycleState cachedLifecycle;
    private volatile String cachedPhaseId;
    private volatile boolean cachedEpilogueFired;
    private volatile PersistenceManager.SettlementRecord cachedSettlement;
    private volatile int cachedTownHallStage = -1;
    private volatile long cacheUpdatedAtMs = 0L;
    private static final long CACHE_TTL_MS = 15_000L;

    public void refreshRuntimeCache() {
        PersistenceManager.EventStateRecord st = persistence.loadEventState(id()).orElse(null);
        if (st != null) {
            cachedLifecycle = st.lifecycleState();
            cachedPhaseId = st.currentPhaseId();
            cachedEpilogueFired = st.epilogueFired();
        } else {
            cachedLifecycle = EventLifecycleState.SCHEDULED;
            cachedPhaseId = phaseManager != null ? phaseManager.firstPhase().id() : "remnants_of_the_past";
            cachedEpilogueFired = false;
        }
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        cachedSettlement = persistence.loadSettlement(sid).orElse(null);
        int thStage = -1;
        for (PersistenceManager.ConstructionRecord rec : persistence.loadAllConstructions(sid)) {
            if ("town_hall".equals(rec.projectId())) {
                thStage = rec.stageIndex();
                break;
            }
        }
        cachedTownHallStage = thStage;
        cacheUpdatedAtMs = System.currentTimeMillis();
    }

    private void ensureCacheFresh() {
        if (cacheUpdatedAtMs == 0L || System.currentTimeMillis() - cacheUpdatedAtMs > CACHE_TTL_MS) {
            refreshRuntimeCache();
        }
    }

    public FirstSettlementModule(
            JavaPlugin plugin,
            PersistenceManager persistence,
            EventManager eventManager,
            BlueMapHook blueMapHook,
            CoreProtectHook coreProtectHook,
            Logger logger
    ) {
        this.plugin = plugin;
        this.persistence = persistence;
        this.eventManager = eventManager;
        this.blueMapHook = blueMapHook;
        this.coreProtectHook = coreProtectHook;
        this.logger = logger;
        loadConfigs();
    }

    public void saveDefaultEventConfigs() {
        String[] files = {
                "events/first_settlement/event.yml",
                "events/first_settlement/phases.yml",
                "events/first_settlement/contracts.yml",
                "events/first_settlement/dialogues.yml"
        };
        for (String rel : files) {
            File target = new File(plugin.getDataFolder(), rel);
            if (!target.exists()) {
                plugin.saveResource(rel, false);
            }
        }
    }

    public void loadConfigs() {
        saveDefaultEventConfigs();
        try (InputStream eventIn = openConfigStream("events/first_settlement/event.yml");
             InputStream phasesIn = openConfigStream("events/first_settlement/phases.yml");
             InputStream contractsIn = openConfigStream("events/first_settlement/contracts.yml");
             InputStream dialoguesIn = openConfigStream("events/first_settlement/dialogues.yml")) {
            this.config = EventConfig.fromYaml(eventIn);
            this.phaseManager = PhaseManager.fromYaml(phasesIn, config.timezone(), config.calendarGates());
            this.scaler = new ActivityScaler(config);
            this.contractManager = ContractManager.fromYaml(contractsIn);
            this.dialogueManager = DialogueManager.fromYaml(dialoguesIn);
        } catch (IOException e) {
            throw new IllegalStateException("Не вдалося завантажити конфігурацію first_settlement", e);
        }
    }

    private InputStream openConfigStream(String path) throws IOException {
        File diskFile = new File(plugin.getDataFolder(), path);
        if (diskFile.exists() && diskFile.isFile()) {
            return new FileInputStream(diskFile);
        }
        InputStream in = plugin.getResource(path);
        if (in == null) {
            throw new IOException("Відсутній ресурс плагіна: " + path);
        }
        return in;
    }

    @Override
    public String id() {
        return config.id();
    }

    @Override
    public String displayName() {
        return config.displayName();
    }

    @Override
    public EventConfig config() {
        return config;
    }

    @Override
    public void onRegister() {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        this.rewardManager = new RewardManager(config, persistence, sid);
        this.deliveryManager = new DeliveryManager(config.id(), sid, persistence);
        this.contractGui = new ContractGui(contractManager, deliveryManager, phaseManager,
                this::boardResourceStatus, this::boardConstructionStatus, this::boardMissingResourceKeys,
                () -> persistence.loadEventState(id()).orElse(null));
        this.constructionQueue = new ConstructionQueue(plugin, config, persistence, logger);
        this.locator = new SettlementLocator(config, persistence, constructionQueue, coreProtectHook, logger);
        this.npcManager = new NPCManager(plugin, persistence, dialogueManager, phaseManager, sid, logger,
                this::handleNpcClick);

        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::pollPlayers, 10L, 10L);
        Bukkit.getPluginManager().registerEvents(contractGui, plugin);
        Bukkit.getPluginManager().registerEvents(npcManager, plugin);
        refreshRuntimeCache();
    }

    @Override
    public void onActivate(Instant now) {
        logger.info("[TheFirstSettlement] Подію активовано! (" + config.startInstant() + " -> " + config.endInstant() + ")");
        World world = getEventWorld();
        if (world != null) {
            ensureOutpostInitialized(world, now);
        }
        String phaseId = persistence.loadEventState(id())
                .map(PersistenceManager.EventStateRecord::currentPhaseId).orElse(phaseManager.firstPhase().id());
        quotaFor(phaseManager.byId(phaseId).orElse(phaseManager.firstPhase()));
        if (now.isBefore(config.endInstant())) {
            Bukkit.broadcast(Component.text("§6§l[Перше поселення] §eДавні шляхи відкриваються! Незабаром ви отримаєте старий лист першопрохідця."));
        }
        refreshRuntimeCache();
    }

    @Override
    public void onPhaseEnter(PhaseDef phase, Instant now) {
        logger.info("[TheFirstSettlement] Новий етап: " + phase.title() + " (" + phase.titleUk() + ")");
        quotaFor(phase);
        Bukkit.broadcast(Component.text("§6§l[Перше поселення] §eНова віха історії: §f" + phase.titleUk()));

        World world = getEventWorld();
        if (world != null) {
            PersistenceManager.SettlementRecord settlement = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
            boolean discovered = settlement != null && settlement.discovered();
            if (discovered) {
                scheduleConstruction(phase.order(), now);
                npcManager.ensureUnlockedSpawned(world, phase.id(), true);
            }
        }
        refreshRuntimeCache();
    }

    @Override
    public void onTick(Instant now) {
        try {
            World world = getEventWorld();
            if (world == null) return;

            PersistenceManager.EventStateRecord state = persistence.loadEventState(id()).orElse(null);
            if (state == null) return;

            if (!state.epilogueFired()) ensureOutpostInitialized(world, now);
            PersistenceManager.SettlementRecord settlement = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
            // Після сезону незнайдені руїни залишаються в тому самому стані.
            if (settlement == null || (state.epilogueFired() && !settlement.discovered())) return;

            // Хто вже в грі на момент старту, отримує лист без перезаходу
            if (!state.epilogueFired()) Bukkit.getOnlinePlayers().forEach(this::giveStarterLetter);

            Map<String, Integer> phaseProgress = JsonMini.readIntMap(settlement.phaseProgressJson());
            Optional<PhaseDef> nextOpt = phaseManager.evaluateTransition(
                    state.currentPhaseId(), now, settlement.discovered(), phaseProgress);
            // Крім очок прогресу, перехід вимагає доставленої квоти ресурсів; фінальна дата квоти не чекає
            if (nextOpt.isPresent() && (nextOpt.get().isEpilogue()
                    || (missingResources(state.currentPhaseId(), phaseProgress).isEmpty()
                            && hasReadyHomeFor(nextOpt.get())))) {
                PhaseDef next = nextOpt.get();
                // Перечитуємо: перевірка квот могла щойно зафіксувати нову
                state = persistence.loadEventState(id()).orElse(state);
                persistence.saveEventState(new PersistenceManager.EventStateRecord(
                        state.eventId(), state.lifecycleState(), next.id(), now.getEpochSecond(),
                        state.epilogueFired(), state.overrideMode(), state.lockedScalingJson(), now.getEpochSecond()
                ));
                onPhaseEnter(next, now);
                state = persistence.loadEventState(id()).orElse(state);
            }

            if (state.lifecycleState() == EventLifecycleState.ACTIVE) {
                announceStall(state.currentPhaseId(), now);
                announceNameVote(now);
            }
            // Позначки вище могли змінити запис поселення
            settlement = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(settlement);

            if (settlement.discovered()) {
                // Планування розблокованих проєктів, що ще не завершені
                PhaseDef curPhase = phaseManager.byId(state.currentPhaseId()).orElse(phaseManager.firstPhase());
                scheduleConstruction(curPhase.order(), now);
                constructionQueue.tick(world, SettlementState.DEFAULT_SETTLEMENT_ID, now);
                placeExpeditionMarkers(world, settlement, state.currentPhaseId());
                npcManager.ensureUnlockedSpawned(world, state.currentPhaseId(), true);

                if (state.lifecycleState() == EventLifecycleState.PERSISTENT) {
                    tickPostEventClosure(world, now);
                }

                if (!markerSynced && settlement.centerX() != null && settlement.centerY() != null && settlement.centerZ() != null) {
                    String label = settlement.name() != null && !settlement.name().isBlank() ? settlement.name() : "Перше поселення";
                    String detail = isSettlementFullyRestored()
                            ? "Повністю відбудоване поселення"
                            : "Історичний центр The First Settlement";
                    blueMapHook.updateSettlementMarker(world.getName(), label,
                            settlement.centerX(), settlement.centerY(), settlement.centerZ(), detail);
                    markerSynced = true;
                }
            }
        } finally {
            refreshRuntimeCache();
        }
    }

    @Override
    public void onEpilogueEnter(Instant now) {
        logger.info("[TheFirstSettlement] Перехід до Епілогу — поселення стає постійним хабом світу.");
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        PersistenceManager.SettlementRecord cur = persistence.loadSettlement(sid).orElse(null);
        rewardManager.freezeFounders(now);
        boolean discovered = cur != null && cur.discovered();
        String chosenName = discovered ? chooseWinningSettlementName() : null;
        boolean restored = discovered && EpilogueTransition.isFullyRestored(
                persistence.loadAllConstructions(sid), ConstructionQueue.stageCount() - 1);

        if (discovered) {
            Map<String, Integer> prog = new LinkedHashMap<>(JsonMini.readIntMap(cur.phaseProgressJson()));
            prog.put(EpilogueTransition.KEY_LAST_SELF_BUILD_H, (int) (now.getEpochSecond() / 3600L));
            if (restored) {
                prog.put(EpilogueTransition.KEY_FULLY_RESTORED, 1);
            }
            persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                    cur.settlementId(), chosenName, cur.world(),
                    cur.centerX(), cur.centerY(), cur.centerZ(),
                    cur.discovered(), cur.discoveredUtc(), cur.discoveredByUuid(),
                    cur.storageJson(), JsonMini.toJson(prog), cur.unlockedNpcsJson(), cur.placedInitial()
            ));
        }

        World world = getEventWorld();
        if (world != null && discovered && cur.centerX() != null && cur.centerY() != null && cur.centerZ() != null) {
            placeCommemorativeSign(world, cur.centerX(), cur.centerY(), cur.centerZ(), chosenName, restored);
            String markerDetail = restored
                    ? "Повністю відбудоване поселення"
                    : "Форпост · відбудова триває";
            blueMapHook.updateSettlementMarker(world.getName(), chosenName,
                    cur.centerX(), cur.centerY(), cur.centerZ(), markerDetail);
            markerSynced = true;
        }

        persistence.loadEventState(id()).ifPresent(st -> persistence.saveEventState(
                new PersistenceManager.EventStateRecord(
                        st.eventId(), st.lifecycleState(), phaseManager.epiloguePhase().id(),
                        now.getEpochSecond(), true, st.overrideMode(), st.lockedScalingJson(), now.getEpochSecond()
                )));

        Bukkit.broadcast(Component.text("§6§l[Перше поселення] §e" + seasonSummary(discovered, restored, chosenName)));
        if (discovered) {
            Bukkit.broadcast(Component.text("§7Нагороди учасників — у будь-якого жителя."));
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            markPlayerNotice(online.getUniqueId(), EpilogueTransition.NOTICE_EPILOGUE);
            if (restored) {
                markPlayerNotice(online.getUniqueId(), EpilogueTransition.NOTICE_RESTORED);
            }
        }
        refreshRuntimeCache();
    }

    private static String seasonSummary(boolean discovered, boolean restored, String name) {
        if (!discovered) return "Сезон завершився. Покинутий форпост залишився невідкритим.";
        if (restored) return "Сезон завершився. Поселення «" + name + "» повністю відбудоване.";
        return "Сезон завершився. Громада відкрила форпост «" + name
                + "». Майстри продовжать відбудову.";
    }

    public boolean seasonEnded() {
        ensureCacheFresh();
        return cachedEpilogueFired;
    }

    private void tickPostEventClosure(World world, Instant now) {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(sid).orElse(null);
        if (set == null) return;
        Map<String, Integer> prog = new LinkedHashMap<>(JsonMini.readIntMap(set.phaseProgressJson()));
        List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(sid);
        int maxStage = ConstructionQueue.stageCount() - 1;

        if (EpilogueTransition.isFullyRestored(all, maxStage)) {
            if (prog.getOrDefault(EpilogueTransition.KEY_FULLY_RESTORED, 0) == 0) {
                prog.put(EpilogueTransition.KEY_FULLY_RESTORED, 1);
                persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                        set.settlementId(), set.name(), set.world(),
                        set.centerX(), set.centerY(), set.centerZ(),
                        set.discovered(), set.discoveredUtc(), set.discoveredByUuid(),
                        set.storageJson(), JsonMini.toJson(prog), set.unlockedNpcsJson(), set.placedInitial()
                ));
                String chosenName = (set.name() != null && !set.name().isBlank()) ? set.name() : "Перше поселення";
                if (set.centerX() != null && set.centerY() != null && set.centerZ() != null) {
                    placeCommemorativeSign(world, set.centerX(), set.centerY(), set.centerZ(), chosenName, true);
                    blueMapHook.updateSettlementMarker(world.getName(), chosenName,
                            set.centerX(), set.centerY(), set.centerZ(),
                            "Повністю відбудоване поселення");
                }
                Bukkit.broadcast(Component.text("§6§l[Перше поселення] §eІсторію відбудови завершено! §f«"
                        + chosenName + "» §eстоїть у повній красі як постійний центр світу."));
                for (Player online : Bukkit.getOnlinePlayers()) {
                    markPlayerNotice(online.getUniqueId(), EpilogueTransition.NOTICE_RESTORED);
                }
            }
            return;
        }

        boolean hasActiveBuild = all.stream().anyMatch(c ->
                "WAITING_DELAY".equals(c.state()) || "WAITING_HIDDEN".equals(c.state()) || "BUILDING".equals(c.state()));
        boolean hasUnfinishedIdle = all.stream().anyMatch(c ->
                c.stageIndex() < maxStage && "IDLE".equals(c.state()));
        long lastHour = prog.getOrDefault(EpilogueTransition.KEY_LAST_SELF_BUILD_H, (int) (now.getEpochSecond() / 3600L));

        if (!EpilogueTransition.shouldTriggerBackgroundStep(
                config.epilogueBackgroundSelfFinish(), config.epilogueSelfBuildIntervalHours(),
                hasActiveBuild, hasUnfinishedIdle, lastHour, now.getEpochSecond())) {
            return;
        }

        List<String> planOrder = SettlementState.GENERAL_PLAN.stream().map(SettlementState.PlotDef::id).toList();
        EpilogueTransition.pickNextBackgroundProject(all, planOrder, maxStage).ifPresent(next -> {
            constructionQueue.scheduleNextStageIfIdle(sid, next.projectId(), Map.of(), now);
            prog.put(EpilogueTransition.KEY_LAST_SELF_BUILD_H, (int) (now.getEpochSecond() / 3600L));
            persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                    set.settlementId(), set.name(), set.world(),
                    set.centerX(), set.centerY(), set.centerZ(),
                    set.discovered(), set.discoveredUtc(), set.discoveredByUuid(),
                    set.storageJson(), JsonMini.toJson(prog), set.unlockedNpcsJson(), set.placedInitial()
            ));
            logger.info("[TheFirstSettlement] Фонові майстри взялися за наступну стадію споруди '" + next.projectId() + "'.");
        });
    }

    private void markPlayerNotice(UUID uuid, String key) {
        Set<String> set = JsonMini.readStringSet(persistence.getRewardsClaimedJson(uuid));
        if (set.add(key)) {
            persistence.setRewardsClaimedJson(uuid, JsonMini.toJson(set));
        }
    }

    public boolean isSettlementFullyRestored() {
        List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(SettlementState.DEFAULT_SETTLEMENT_ID);
        return EpilogueTransition.isFullyRestored(all, ConstructionQueue.stageCount() - 1);
    }

    @Override
    public void onShutdown() {
        // SQLite flush виконується централізовано у AdventureEventsPlugin.onDisable()
    }

    public void reloadConfigs() {
        loadConfigs();
        outpostBlocked = false;
        nextOutpostAttempt = Instant.EPOCH;
        locatingOutpost = false;
        if (rewardManager != null) rewardManager.reloadDependencies(config);
        if (contractGui != null) contractGui.reloadDependencies(contractManager, phaseManager);
        if (npcManager != null) npcManager.reloadDependencies(dialogueManager, phaseManager);
        if (constructionQueue != null) constructionQueue.reloadConfig(config);
        if (locator != null) locator.reloadConfig(config);
        refreshRuntimeCache();
        logger.info("[TheFirstSettlement] Конфігурацію YAML перезавантажено та застосовано до всіх менеджерів.");
    }

    private void ensureOutpostInitialized(World world, Instant now) {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        PersistenceManager.SettlementRecord existing = persistence.loadSettlement(sid).orElse(null);
        if (outpostBlocked || locatingOutpost || now.isBefore(nextOutpostAttempt)
                || (existing != null && existing.placedInitial())) {
            return;
        }
        locatingOutpost = true;
        if (existing != null && existing.centerX() != null && existing.centerY() != null && existing.centerZ() != null) {
            int cx = existing.centerX();
            int cy = existing.centerY();
            int cz = existing.centerZ();
            locator.findConflictAsync(plugin, world, cx, cy, cz, conflict -> {
                locatingOutpost = false;
                if (seasonEnded()) return;
                if (conflict.isPresent()) {
                    outpostBlocked = !SettlementLocator.CHUNK_LOAD_FAILED.equals(conflict.get());
                    if (!outpostBlocked) nextOutpostAttempt = Instant.now().plusSeconds(60);
                    logger.warning("[TheFirstSettlement] Форпост не розміщено: " + conflict.get());
                    return;
                }
                locator.initializeOutpost(world, sid, cx, cy, cz, now);
                refreshRuntimeCache();
            });
        } else {
            locator.locateBestCenterAsync(plugin, world, best -> {
                locatingOutpost = false;
                if (seasonEnded()) return;
                if (best == null) {
                    outpostBlocked = true;
                    logger.severe("[TheFirstSettlement] Не знайдено місця без слідів гравців. Форпост не розміщено: "
                            + "виберіть точку вручну — /advadmin settlement setcenter <x> <z>.");
                    return;
                }
                locator.initializeOutpost(world, sid, best[0], best[1], best[2], now);
                refreshRuntimeCache();
            }, () -> {
                locatingOutpost = false;
                nextOutpostAttempt = Instant.now().plusSeconds(60);
                logger.warning("[TheFirstSettlement] Повторю пошук форпосту після помилок завантаження чанків.");
            });
        }
    }

    /** Квота фази: фіксується при першому зверненні й далі не змінюється. */
    public Map<String, Integer> quotaFor(PhaseDef phase) {
        PersistenceManager.EventStateRecord cur = persistence.loadEventState(id()).orElse(null);
        if (cur == null) return Map.of();
        Map<String, String> allLocked = JsonMini.readStringMap(cur.lockedScalingJson());
        String locked = allLocked.get(phase.id());
        if (locked != null) return JsonMini.readIntMap(locked);

        long now = Instant.now().getEpochSecond();
        int activePlayers = persistence.countActivePlayersSince(now - config.activeWindowDays() * 86400L);
        Map<String, Integer> quota = ResourceEconomy.onlySourced(
                scaler.scaleForPhase(activePlayers, phase),
                contractManager.storageSources(phaseManager, phase.id()));
        allLocked.put(phase.id(), JsonMini.toJson(quota));
        persistence.saveEventState(new PersistenceManager.EventStateRecord(
                cur.eventId(), cur.lifecycleState(), cur.currentPhaseId(), cur.phaseStartedUtc(),
                cur.epilogueFired(), cur.overrideMode(), JsonMini.toJson(allLocked), now
        ));
        return quota;
    }

    /** Ресурси, яких ще бракує, щоб закрити поточну та всі попередні фази. */
    public Map<String, Integer> missingResources(String phaseId, Map<String, Integer> progress) {
        PhaseDef cur = phaseManager.byId(phaseId).orElse(phaseManager.firstPhase());
        List<Map<String, Integer>> quotas = phaseManager.allPhases().stream()
                .filter(p -> p.order() <= cur.order() && !p.isEpilogue())
                .map(this::quotaFor)
                .toList();
        return ResourceEconomy.missing(quotas, progress);
    }

    /** Ставить у чергу наступні стадії розблокованих споруд, якщо на складі є ресурси. */
    /** «деревини (ще багато), їжі (вже небагато)» або порожній рядок. */
    private Set<String> boardMissingResourceKeys(String phaseId) {
        PersistenceManager.SettlementRecord set = cachedSettlement != null
                ? cachedSettlement
                : persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null) return Set.of();
        return missingResources(phaseId, JsonMini.readIntMap(set.phaseProgressJson())).keySet();
    }

    private List<String> boardResourceStatus(String phaseId) {
        PersistenceManager.SettlementRecord set = cachedSettlement != null
                ? cachedSettlement
                : persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null) return List.of("§7Усього достатньо для цього етапу.");
        Map<String, Integer> missing = missingResources(phaseId, JsonMini.readIntMap(set.phaseProgressJson()));
        if (missing.isEmpty()) return List.of("§7Усього достатньо для цього етапу.");
        Map<String, Integer> quota = quotaFor(phaseManager.byId(phaseId).orElse(phaseManager.firstPhase()));
        return missing.entrySet().stream()
                .map(e -> "§7" + RESOURCE_NAMES_UK.getOrDefault(e.getKey(), e.getKey()) + " — §f"
                        + ResourceEconomy.amountWord(e.getValue(), quota.getOrDefault(e.getKey(), 0)))
                .toList();
    }

    private boolean hasReadyHomeFor(PhaseDef next) {
        return !"place_to_call_home".equals(next.id()) || hasCompletedHome(
                persistence.loadAllConstructions(SettlementState.DEFAULT_SETTLEMENT_ID));
    }

    static boolean hasCompletedHome(List<PersistenceManager.ConstructionRecord> projects) {
        return projects.stream().anyMatch(project ->
                ("house_north".equals(project.projectId()) || "house_south".equals(project.projectId()))
                        && project.stageIndex() >= ConstructionQueue.stageCount() - 1);
    }

    private List<String> boardConstructionStatus(String phaseId) {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        var settlement = persistence.loadSettlement(sid).orElse(null);
        if (settlement == null) return List.of();
        var stock = JsonMini.readIntMap(settlement.storageJson());
        List<String> lore = new ArrayList<>();
        for (var project : persistence.loadAllConstructions(sid)) {
            var plot = SettlementState.BY_ID.get(project.projectId());
            if (plot == null || !phaseManager.isPhaseUnlocked(phaseId, plot.requiredPhase())) continue;
            String status;
            if (project.stageIndex() >= ConstructionQueue.stageCount() - 1) {
                status = "готово";
            } else {
                status = switch (project.state()) {
                    case "WAITING_DELAY" -> "матеріали зарезервовано · робота за розкладом";
                    case "WAITING_HIDDEN" -> "матеріали зарезервовано · чекаємо, поки гравці відійдуть";
                    case "BUILDING" -> "тривають роботи";
                    case "PAUSED_CONFLICT" -> "ділянку зайнято · потрібна перевірка";
                    case "FAILED" -> "роботи зупинено · потрібен адміністратор";
                    default -> {
                        var phase = phaseManager.byId(plot.requiredPhase()).orElseThrow();
                        var cost = ResourceEconomy.stageCost(quotaFor(phase), phase.unlockedProjects().size(),
                                ConstructionQueue.stageCount() - 1);
                        yield ResourceEconomy.canAfford(stock, cost) ? "матеріалів достатньо · у черзі"
                                : phaseManager.epiloguePhase().id().equals(phaseId) && config.epilogueBackgroundSelfFinish()
                                ? "чекає фонової відбудови" : "бракує матеріалів для наступної стадії";
                    }
                };
            }
            lore.add("§7" + plot.displayUk() + " · " + status);
        }
        return lore;
    }

    private String describeMissing(String phaseId, Map<String, Integer> progress) {
        Map<String, Integer> quota = quotaFor(phaseManager.byId(phaseId).orElse(phaseManager.firstPhase()));
        return missingResources(phaseId, progress).entrySet().stream()
                .map(e -> RESOURCE_NAMES_UK.getOrDefault(e.getKey(), e.getKey()) + " ("
                        + ResourceEconomy.amountWord(e.getValue(), quota.getOrDefault(e.getKey(), 0)) + ")")
                .collect(Collectors.joining(", "));
    }

    /** Раз на добу пояснює, чому нова віха не настала, хоча її дата вже прийшла. */
    private void announceStall(String phaseId, Instant now) {
        PhaseDef next = phaseManager.nextPhase(phaseId).orElse(null);
        if (next == null || next.isEpilogue() || !phaseManager.isCalendarOpen(next, now)
                || Bukkit.getOnlinePlayers().isEmpty()) return;
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null) return;
        int today = (int) java.time.LocalDate.ofInstant(now, config.timezone()).toEpochDay();
        if (!markOnce(set, "stall:" + phaseId, today)) return;

        String lacking = describeMissing(phaseId, JsonMini.readIntMap(set.phaseProgressJson()));
        String reason = !set.discovered() ? "покинутий форпост ще не знайдено."
                : !lacking.isEmpty() ? "бракує: " + lacking + "."
                : "remnants_of_the_past".equals(phaseId)
                ? sharedDiaryStatus(JsonMini.readIntMap(set.phaseProgressJson()))
                : !hasReadyHomeFor(next) ? "для заселення потрібен один готовий будинок. Стан робіт є на дошці."
                : "виконуйте доручення мешканців, щоб завершити етап.";
        Bukkit.broadcast(Component.text("§6§l[Перше поселення] §eЧас нової віхи настав, але " + reason));
    }

    /** Оголошує голосування за назву, коли настає дата заснування, навіть якщо етапи відстають. */
    private void announceNameVote(Instant now) {
        if (!isNameVoteOpen(now) || Bukkit.getOnlinePlayers().isEmpty()) return;
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set != null && set.discovered() && markOnce(set, "vote_announced", 1)) {
            Bukkit.broadcast(VOTE_INVITE);
        }
    }

    private Instant nameVoteOpensAt() {
        Instant phaseStart = phaseManager.byId("foundation")
                .map(p -> p.startDate().atStartOfDay(config.timezone()).toInstant()).orElse(config.endInstant());
        return persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID)
                .filter(set -> set.discovered() && set.discoveredUtc() != null)
                .map(set -> Instant.ofEpochSecond(Math.max(set.discoveredUtc(), phaseStart.getEpochSecond())))
                .orElse(config.endInstant());
    }

    public boolean isNameVoteOpen(Instant now) {
        return !now.isBefore(nameVoteOpensAt()) && now.isBefore(config.endInstant())
                && persistence.loadEventState(id())
                        .map(state -> state.lifecycleState() == EventLifecycleState.ACTIVE && !state.epilogueFired())
                        .orElse(false);
    }

    public Map<String, Integer> nameVoteTally() {
        return persistence.tallyNameVotes(nameVoteOpensAt().getEpochSecond(), config.endInstant().getEpochSecond());
    }

    /** Записує позначку; {@code false}, якщо там уже те саме значення. */
    private boolean markOnce(PersistenceManager.SettlementRecord set, String key, int value) {
        Map<String, Integer> progress = new LinkedHashMap<>(JsonMini.readIntMap(set.phaseProgressJson()));
        if (Integer.valueOf(value).equals(progress.put(key, value))) return false;
        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                set.settlementId(), set.name(), set.world(),
                set.centerX(), set.centerY(), set.centerZ(),
                set.discovered(), set.discoveredUtc(), set.discoveredByUuid(),
                set.storageJson(), JsonMini.toJson(progress), set.unlockedNpcsJson(), set.placedInitial()
        ));
        return true;
    }

    private void scheduleConstruction(int upToOrder, Instant now) {
        for (PhaseDef p : phaseManager.allPhases()) {
            // Епілог перелічує всі споруди, але платяться вони з бюджету фази, що їх відкрила
            if (p.isEpilogue() || p.order() > upToOrder || p.unlockedProjects().isEmpty()) continue;
            Map<String, Integer> cost = ResourceEconomy.stageCost(
                    quotaFor(p), p.unlockedProjects().size(), ConstructionQueue.stageCount() - 1);
            for (String projectId : p.unlockedProjects()) {
                constructionQueue.scheduleNextStageIfIdle(SettlementState.DEFAULT_SETTLEMENT_ID, projectId, cost, now);
            }
        }
    }

    private String chooseWinningSettlementName() {
        Map<String, Integer> tally = nameVoteTally();
        if (tally.isEmpty()) {
            return "Зоряне Вогнище";
        }
        return tally.keySet().iterator().next();
    }

    private void placeCommemorativeSign(World world, int cx, int cy, int cz, String settlementName, boolean restored) {
        int sx = cx + 1;
        int sz = cz - 1;
        int sy = SettlementLocator.groundY(world, sx, sz) + 1;
        Block b = world.getBlockAt(sx, sy, sz);
        b.setType(Material.OAK_SIGN, false);
        if (b.getState() instanceof Sign sign) {
            var front = sign.getSide(Side.FRONT);
            front.line(0, Component.text("§6«" + settlementName + "»"));
            front.line(1, Component.text(restored ? "Відбудовано" : "Форпост"));
            front.line(2, Component.text(restored ? "повністю" : "Відбудова триває"));
            front.line(3, Component.text("Громада YMC"));
            sign.update();
        }
    }

    private void handleNpcClick(Player player, String role, DialogueManager.NpcProfile profile) {
        PersistenceManager.EventStateRecord state = persistence.loadEventState(id()).orElse(null);
        String phaseId = state != null ? state.currentPhaseId() : "remnants_of_the_past";
        String dialoguePhase = phaseId;
        if (state != null && state.lifecycleState() == EventLifecycleState.PERSISTENT
                && !isSettlementFullyRestored() && profile.lines().containsKey("epilogue_restoring")) {
            dialoguePhase = "epilogue_restoring";
        }
        PersistenceManager.SettlementRecord settlement = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        List<PersistenceManager.ConstructionRecord> constructions =
                persistence.loadAllConstructions(SettlementState.DEFAULT_SETTLEMENT_ID);
        boolean hasActiveBuild = constructions.stream()
                .anyMatch(c -> "BUILDING".equals(c.state()) || "WAITING_DELAY".equals(c.state()));

        String line = dialogueManager.pickLine(role, dialoguePhase, settlement, hasActiveBuild);
        if (NPCManager.isCamping(role, constructions)) {
            line = ("farmer".equals(role) ? "Ферму" : "Кузню")
                    + " ще не збудовано, тому я поки біля криниці. Принесеш припасів — майстри візьмуться до неї.";
        }
        grantFounderRewards(player, state);
        constructions.stream()
                .filter(c -> "PAUSED_CONFLICT".equals(c.state()) && c.lastError() != null)
                .forEach(c -> player.sendMessage("§eРоботу зупинено: §f" + c.lastError()));

        String hint = constructions.stream().anyMatch(c -> "WAITING_HIDDEN".equals(c.state()))
                ? "Майстри чекають, поки довкола стихне."
                : null;

        // Є замовлення — одразу дошка, а репліка NPC — у книзі всередині GUI (слот 3)
        List<ContractDef> available = contractManager.availableForPhase(phaseManager, phaseId, role);
        if (!available.isEmpty()) {
            ContractGui.NpcSpeech speech = new ContractGui.NpcSpeech(
                    profile.displayName().replace('&', '§'), line, hint);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    contractGui.open(player, phaseId, role,
                            profile.titleRole().isBlank() ? "Замовлення" : profile.titleRole(), speech);
                }
            }, 2L);
            return;
        }

        player.sendMessage(profile.displayName().replace('&', '§') + " §7» §f" + line);
        if (hint != null) {
            player.sendMessage("§7" + hint);
        }
        // Дієгетична підказка без чисел: що саме гальмує поселення
        Map<String, Integer> progress = settlement == null
                ? Map.of() : JsonMini.readIntMap(settlement.phaseProgressJson());
        String lacking = describeMissing(phaseId, progress);
        if (!lacking.isEmpty()) {
            player.sendMessage("§7Поселенню ще бракує: §f" + lacking);
        }
    }

    /** Клік по будь-якому жителю після заснування віддає нагороди: команду набирати не треба. */
    private void grantFounderRewards(Player player, PersistenceManager.EventStateRecord state) {
        if (state == null || (state.lifecycleState() != EventLifecycleState.EPILOGUE
                && state.lifecycleState() != EventLifecycleState.PERSISTENT)) return;
        List<String> granted = rewardManager.claimFounderRewards(player, getEventWorld(), isSettlementFullyRestored());
        if (!granted.isEmpty()) {
            player.sendMessage("§a✦ Нагороди Засновника: §f" + String.join(", ", granted));
        }
    }

    private void triggerDiscovery(Player player, PersistenceManager.SettlementRecord settlement, Instant now) {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        Map<String, Integer> progress = new LinkedHashMap<>(JsonMini.readIntMap(settlement.phaseProgressJson()));
        // Решту 5 очок етапу дає зібраний щоденник (див. DeliveryManager.recordFragment)
        progress.merge("remnants_of_the_past", 10, Integer::sum);

        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                sid, settlement.name(), settlement.world(),
                settlement.centerX(), settlement.centerY(), settlement.centerZ(),
                true, now.getEpochSecond(), player.getUniqueId().toString(),
                settlement.storageJson(), JsonMini.toJson(progress), settlement.unlockedNpcsJson(), true
        ));

        persistence.recordStoryContribution(id(), "story:outpost", player.getUniqueId(), now.getEpochSecond());
        persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                player.getUniqueId(), "echoes_of_outpost", 1, 1, true, "[]", now.getEpochSecond()
        ));

        World world = getEventWorld();
        if (world != null) {
            Location center = new Location(world, settlement.centerX(), settlement.centerY() + 1.0, settlement.centerZ());
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, center, 40, 2.0, 1.5, 2.0, 0.02);
            world.playSound(center, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
            npcManager.ensureUnlockedSpawned(world, "remnants_of_the_past", true);
            blueMapHook.updateSettlementMarker(world.getName(), "Перше поселення",
                    settlement.centerX(), settlement.centerY(), settlement.centerZ(),
                    "Відкрито гравцем " + player.getName());
            markerSynced = true;
        }
        Bukkit.broadcast(Component.text("§6§l[Перше поселення] §f" + player.getName()
                + " §eвіднайшов покинутий форпост! Попереду — відновлення першого вогнища."));
        Bukkit.broadcast(Component.text("§7Колишні мешканці лишили записи. Пошукайте їх у скринях і бочках біля криниці, вежі та складу."));
        refreshRuntimeCache();
    }

    public int diaryFragmentCount() {
        return Math.min(3, dialogueManager.fragments().size());
    }

    public String sharedDiaryStatus(Map<String, Integer> progress) {
        List<String> missing = new ArrayList<>();
        List<String> places = List.of("від криниці", "з вежі", "зі складу");
        int total = diaryFragmentCount();
        for (int i = 0; i < total; i++) {
            if (!progress.containsKey("diary:frag_" + (i + 1))) missing.add(places.get(i));
        }
        return "Спільний щоденник: " + (total - missing.size()) + "/" + total
                + (missing.isEmpty() ? ". Зібрано." : (missing.size() == 1 ? ". Бракує запису " : ". Бракує записів ")
                + String.join(", ", missing) + ".");
    }

    private boolean giveInvoiceIfNeeded(Player player) {
        if (persistence.getLastCompletionTime(player.getUniqueId(), "the_missing_supplies") != null) return false;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (RewardManager.isInvoice(item)) return false;
        }
        rewardManager.giveOrDrop(player, rewardManager.createInvoice());
        player.sendMessage("§6✦ Серед мотлоху знайдено накладну старих припасів. Інтендант на неї чекає.");
        return true;
    }

    private final Set<String> markersLoading = new HashSet<>();

    /** Один раз ставить орієнтир у точці кожної відкритої експедиції. */
    private void placeExpeditionMarkers(World world, PersistenceManager.SettlementRecord set, String phaseId) {
        if (set.centerX() == null || set.centerZ() == null) return;
        Map<String, Integer> progress = JsonMini.readIntMap(set.phaseProgressJson());
        for (ContractDef c : contractManager.allContracts()) {
            if (c.site() == null || !phaseManager.isPhaseUnlocked(phaseId, c.phase())) continue;
            if (progress.containsKey("site:" + c.id()) || !markersLoading.add(c.id())) continue;
            int[] t = c.site().target(set.centerX(), set.centerZ(), world.getWorldBorder().getSize());
            var chunks = java.util.concurrent.CompletableFuture.allOf(
                    SettlementLocator.requestChunk(world, t[0] >> 4, t[1] >> 4),
                    SettlementLocator.requestChunk(world, (t[0] + 1) >> 4, t[1] >> 4));
            SettlementLocator.finishChunkLoad(chunks, SettlementLocator.onMainThread(plugin), error -> {
                try {
                    if (error != null) {
                        logger.warning("[TheFirstSettlement] Повторю завантаження орієнтира " + c.id() + ": " + error);
                        return;
                    }
                    if (!isEventRunning() || !phaseManager.isPhaseUnlocked(currentPhaseId(), c.phase())) return;
                    buildMarker(world, c, t[0], t[1]);
                    markSitePlaced(c.id());
                } finally {
                    markersLoading.remove(c.id());
                }
            });
        }
    }

    private static final Set<String> LIQUID_OR_ICE_KEYS = Set.of(
            "water", "lava", "ice", "packed_ice", "blue_ice", "frosted_ice"
    );

    /** Чиста перевірка ключа блоку на воду, лаву або лід (для unit-тестів). */
    static boolean isLiquidOrIceKey(String key) {
        return key != null && LIQUID_OR_ICE_KEYS.contains(key);
    }

    private static boolean isWaterOrIce(Block b) {
        return b.isLiquid() || isLiquidOrIceKey(b.getType().getKey().getKey());
    }

    private static void pillarDownToSolid(World world, int x, int startY, int z) {
        int minY = Math.max(world.getMinHeight(), startY - ConstructionQueue.MAX_FOUNDATION_DEPTH);
        for (int py = startY; py >= minY; py--) {
            Block below = world.getBlockAt(x, py, z);
            Material t = below.getType();
            if (t.isSolid() && !isWaterOrIce(below) && !SettlementLocator.isCanopyOrFoliage(t.getKey().getKey())) {
                break;
            }
            below.setType(Material.COBBLESTONE, false);
        }
    }

    private void buildMarker(World world, ContractDef c, int x, int z) {
        int y = SettlementLocator.groundY(world, x, z);
        Block base = world.getBlockAt(x, y, z);
        Block post = world.getBlockAt(x, y + 1, z);
        int y2 = SettlementLocator.groundY(world, x + 1, z);
        Block propGround = world.getBlockAt(x + 1, y2, z);
        Block prop = world.getBlockAt(x + 1, y2 + 1, z);
        for (Block b : new Block[]{base, post, propGround, prop}) {
            if (SiteSafety.isManMade(b.getType().getKey().getKey())) {
                logger.info("[TheFirstSettlement] Орієнтир '" + c.id() + "' не ставлю: тут уже є чиясь споруда.");
                return;
            }
        }
        if (isWaterOrIce(base)) {
            pillarDownToSolid(world, x, y - 1, z);
        }
        if (isWaterOrIce(propGround)) {
            propGround.setType(Material.COBBLESTONE, false);
            pillarDownToSolid(world, x + 1, y2 - 1, z);
        }
        base.setType(Material.COBBLESTONE, false);
        post.setType(Material.OAK_SIGN, false);
        if (post.getState() instanceof Sign sign) {
            List<String> lines = wrapForSign(c.titleUk());
            for (int i = 0; i < lines.size() && i < 4; i++) {
                sign.getSide(Side.FRONT).line(i, Component.text(lines.get(i)));
            }
            sign.update();
        }
        String decoration = switch (c.id()) {
            case "expedition_old_road" -> "minecraft:cobblestone_wall";
            case "expedition_lost_mine" -> "minecraft:cauldron";
            default -> "minecraft:campfire[lit=false]";
        };
        prop.setBlockData(Bukkit.createBlockData(decoration), false);
    }

    private static List<String> wrapForSign(String title) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : title.split(" ")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > 14) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(word);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private void markSitePlaced(String contractId) {
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null) return;
        Map<String, Integer> progress = new LinkedHashMap<>(JsonMini.readIntMap(set.phaseProgressJson()));
        progress.put("site:" + contractId, 1);
        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                set.settlementId(), set.name(), set.world(),
                set.centerX(), set.centerY(), set.centerZ(),
                set.discovered(), set.discoveredUtc(), set.discoveredByUuid(),
                set.storageJson(), JsonMini.toJson(progress), set.unlockedNpcsJson(), set.placedInitial()
        ));
        refreshRuntimeCache();
    }

    /** Видає старий лист один раз; нічого не робить, доки місце форпосту ще не визначене. */
    private void giveStarterLetter(Player player) {
        if (!player.isOnline() || seasonEnded() || persistence.isStarterLetterGiven(player.getUniqueId())) return;
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null || set.centerX() == null || set.centerZ() == null) return;
        // Позначка про лист живе в записі активності гравця, тож запис має існувати
        persistence.recordPlayerSeen(player.getUniqueId(), player.getName(), Instant.now().getEpochSecond());
        DialogueManager.LetterDef letter = dialogueManager.starterLetter();
        World world = getEventWorld();
        if (world == null) return;
        Location spawn = world.getSpawnLocation();
        String direction = RewardManager.direction(
                set.centerX() - spawn.getBlockX(), set.centerZ() - spawn.getBlockZ());
        rewardManager.giveOrDrop(player, rewardManager.createStarterLetter(
                direction, letter.title(), letter.author(), letter.pages()));
        persistence.markStarterLetterGiven(player.getUniqueId());
        player.sendMessage("§6[Перше поселення] §eУ вашому інвентарі з'явився §f«" + letter.title() + "»§e!");
        player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.0f);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Instant now = Instant.now();
        persistence.recordPlayerSeen(player.getUniqueId(), player.getName(), now.getEpochSecond());

        try {
            if (!deliveryManager.recoverDelivery(player)) {
                player.sendMessage("§eВинагорода за попередній контракт чекає. Звільніть місце й знову клацніть контракт.");
            }
        } catch (RuntimeException error) {
            logger.log(java.util.logging.Level.WARNING, "Не вдалося відновити поставку " + player.getUniqueId(), error);
            player.sendMessage("§cПопередню поставку ще не відновлено. Спробуйте пізніше.");
        }

        // Пробуджуємо авто-таймер одразу при вході (важливо для pause-when-empty-seconds: 60)
        EventLifecycleState state = eventManager.tickModule(id());
        if (state == EventLifecycleState.ACTIVE
                && !persistence.isStarterLetterGiven(player.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> giveStarterLetter(player), 80L);
        }

        if (state == EventLifecycleState.ACTIVE && isNameVoteOpen(now)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && isNameVoteOpen(Instant.now())) player.sendMessage(VOTE_INVITE);
            }, 120L);
        }

        if (state == EventLifecycleState.PERSISTENT) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline()) return;
                Set<String> notices = JsonMini.readStringSet(persistence.getRewardsClaimedJson(player.getUniqueId()));
                PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
                String name = (set != null && set.name() != null && !set.name().isBlank()) ? set.name() : "Перше поселення";
                boolean discovered = set != null && set.discovered();
                boolean restored = discovered && isSettlementFullyRestored();

                if (!notices.contains(EpilogueTransition.NOTICE_EPILOGUE)) {
                    player.sendMessage("§6§l[Перше поселення] §e" + seasonSummary(discovered, restored, name));
                    if (discovered) player.sendMessage("§7Нагороди учасників — у будь-якого жителя.");
                    if (restored) markPlayerNotice(player.getUniqueId(), EpilogueTransition.NOTICE_RESTORED);
                    markPlayerNotice(player.getUniqueId(), EpilogueTransition.NOTICE_EPILOGUE);
                } else if (restored && !notices.contains(EpilogueTransition.NOTICE_RESTORED)) {
                    player.sendMessage("§6§l[Перше поселення] §eДобрі новини: майстри завершили останні споруди §f«" + name + "»§e!");
                    markPlayerNotice(player.getUniqueId(), EpilogueTransition.NOTICE_RESTORED);
                }
            }, 100L);
        }
    }

    /**
     * Перевіряє положення гравців двічі на секунду. {@code PlayerMoveEvent} не годиться:
     * верхи чи в човні він не спрацьовує, а на кожен крок читав би базу двічі.
     */
    private void pollPlayers() {
        if (!isEventRunning()) return;
        World world = getEventWorld();
        if (world == null || world.getPlayers().isEmpty()) return;

        PersistenceManager.SettlementRecord set = cachedSettlement;
        if (set == null || set.centerX() == null || set.centerZ() == null) return;

        if (set.discovered() || !set.placedInitial() || seasonEnded()) return;

        double r = config.discoveryRadius();
        for (Player player : world.getPlayers()) {
            Location at = player.getLocation();
            // Адміністратор, що оглядає місце, не повинен «відкрити» його замість гравців
            if (!isExploring(player)) continue;
            double dx = at.getX() - set.centerX();
            double dz = at.getZ() - set.centerZ();
            if (dx * dx + dz * dz <= r * r) {
                PersistenceManager.SettlementRecord fresh =
                        persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(set);
                if (!fresh.discovered()) {
                    triggerDiscovery(player, fresh, Instant.now());
                } else {
                    refreshRuntimeCache();
                }
                return; // далі вже відкрите поселення: перечитаємо на наступній перевірці
            }
        }
    }

    private static boolean isExploring(Player player) {
        return player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR;
    }

    public void surveyExpedition(Player player) {
        var settlement = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (!inspectExpedition(player, player.getLocation(), settlement, false)) {
            player.sendMessage("§7Підійдіть до точки відкритої експедиції на поверхні. Координати є у /settlement journal.");
        }
    }

    private boolean inspectExpedition(Player player, Location at,
                                     PersistenceManager.SettlementRecord set, boolean clickedBlock) {
        if (!isExploring(player) || !isEventRunning() || set == null || !set.discovered()
                || set.centerX() == null || set.centerZ() == null
                || !at.getWorld().getName().equalsIgnoreCase(config.worldName())) return false;

        Location playerLocation = player.getLocation();
        String phaseId = currentPhaseId();
        for (ContractDef contract : contractManager.allContracts()) {
            ContractDef.Site site = contract.site();
            if (site == null || !phaseManager.isPhaseUnlocked(phaseId, contract.phase())) continue;
            int[] target = site.target(set.centerX(), set.centerZ(), at.getWorld().getWorldBorder().getSize());
            double dx = at.getX() - (target[0] + 0.5);
            double dz = at.getZ() - (target[1] + 0.5);
            if (clickedBlock ? at.getBlockX() != target[0] || at.getBlockZ() != target[1] : dx * dx + dz * dz > 25) continue;
            int surface = SettlementLocator.groundY(at.getWorld(), target[0], target[1]);
            int playerSurface = SettlementLocator.groundY(at.getWorld(), playerLocation.getBlockX(), playerLocation.getBlockZ());
            if (!canInspectFromHeight(playerLocation.getY(), surface)
                    || !canInspectFromHeight(playerLocation.getY(), playerSurface)) continue;
            if (clickedBlock && Math.abs(at.getBlockY() - surface) > 1) continue;

            UUID uuid = player.getUniqueId();
            if (persistence.loadQuestProgress(uuid, contract.id())
                    .map(PersistenceManager.QuestProgressRecord::completed).orElse(false)) {
                player.sendMessage("§7Огляд уже зараховано. Поверніться до поселення по винагороду.");
                return true;
            }
            Instant now = Instant.now();
            Long last = persistence.getLastCompletionTime(uuid, contract.id());
            ItemStack paper = player.getInventory().getItemInMainHand();
            long remaining = last == null ? 0 : last + contract.cooldownHours() * 3600L - now.getEpochSecond();
            if (remaining > 0) {
                player.sendMessage("§7Наступний звіт можна скласти приблизно через " + ((remaining + 3599) / 3600) + " год.");
                return true;
            }
            if (last != null && (paper.getType() != Material.PAPER || !DeliveryManager.isPlainItem(paper))) {
                player.sendMessage("§eВізьміть звичайний аркуш паперу в основну руку, щоб скласти новий польовий звіт.");
                return true;
            }
            if (!deliveryManager.recordExpedition(uuid, contract, now)) return true;
            if (last == null) {
                rewardManager.giveOrDrop(player, rewardManager.createLoreBook(site.artifact(), "Невідомий", site.story()));
                player.sendMessage("§a✦ Знайдено: §f" + site.artifact() + "§a. Поверніться до поселення по винагороду.");
            } else {
                paper.setAmount(paper.getAmount() - 1);
                player.getInventory().setItemInMainHand(paper);
                player.sendMessage("§a✦ Польовий звіт «" + contract.titleUk() + "» готовий. Поверніться до поселення.");
            }
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
            return true;
        }
        return false;
    }

    static boolean canInspectFromHeight(double playerY, int surfaceY) {
        return playerY >= surfaceY - 1 && playerY <= surfaceY + 4;
    }

    private String currentPhaseId() {
        ensureCacheFresh();
        return cachedPhaseId != null ? cachedPhaseId : phaseManager.firstPhase().id();
    }

    private static boolean isForeignPluginBlock(Block block) {
        if (!(block.getState() instanceof TileState ts)) return false;
        for (org.bukkit.NamespacedKey key : ts.getPersistentDataContainer().getKeys()) {
            String ns = key.getNamespace();
            if ("chartersandcommerce".equals(ns) || "chartersorders".equals(ns)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler
    public void onInteractBlock(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || !isEventRunning()) return;
        World world = block.getWorld();
        if (!world.getName().equalsIgnoreCase(config.worldName())) return;

        PersistenceManager.SettlementRecord set = cachedSettlement;
        if (set == null || set.centerX() == null || set.centerZ() == null) return;

        if (!set.discovered()) return;
        Player player = event.getPlayer();
        int bx = block.getX();
        int bz = block.getZ();

        if (block.getType() == Material.OAK_SIGN && inspectExpedition(player, block.getLocation(), set, true)) {
            event.setCancelled(true);
            return;
        }

        // Дошка контрактів на ратуші (лише коли ратушу добудовано і блок не належить Charters & Commerce)
        if ((block.getType() == Material.LECTERN || block.getType() == Material.OAK_WALL_SIGN)
                && cachedTownHallStage >= 3 && !isForeignPluginBlock(block)) {
            SettlementState.PlotDef hall = SettlementState.BY_ID.get("town_hall");
            if (hall != null) {
                int hx = set.centerX() + hall.dx() + 6;
                int hz = set.centerZ() + hall.dz() + 4;
                if (Math.abs(bx - hx) <= 10 && Math.abs(bz - hz) <= 10) {
                    event.setCancelled(true);
                    contractGui.open(player, currentPhaseId(), null, "Дошка контрактів");
                    return;
                }
            }
        }

        // 3 схованки фрагментів щоденника (криниця, вежа, склад)
        if (!isExploring(player)) return;
        String[] plotIds = {"well_plaza", "watchtower", "warehouse"};
        List<DialogueManager.FragmentDef> frags = dialogueManager.fragments();
        for (int i = 0; i < Math.min(plotIds.length, frags.size()); i++) {
            SettlementState.PlotDef p = SettlementState.BY_ID.get(plotIds[i]);
            if (p == null) continue;
            int px = set.centerX() + p.dx() + 3;
            int pz = set.centerZ() + p.dz() + 3;
            if (Math.abs(bx - px) <= 6 && Math.abs(bz - pz) <= 6
                    && (block.getType() == Material.BARREL || block.getType() == Material.CHEST
                    || block.getType() == Material.LECTERN)) {
                boolean invoiceGiven = false;
                if ("warehouse".equals(plotIds[i])
                        && phaseManager.isPhaseUnlocked(currentPhaseId(), "first_hearth")) {
                    invoiceGiven = giveInvoiceIfNeeded(player);
                }
                String fragId = "frag_" + (i + 1);
                DeliveryManager.DiaryResult diary;
                try {
                    diary = deliveryManager.recordFragment(player.getUniqueId(), fragId, diaryFragmentCount(),
                            Instant.now(), contractManager.byId("a_forgotten_history").orElse(null));
                } catch (RuntimeException error) {
                    event.setCancelled(true);
                    logger.log(java.util.logging.Level.WARNING, "Не вдалося записати знахідку щоденника", error);
                    player.sendMessage("§cЗапис не збережено. Спробуйте оглянути схованку знову.");
                    return;
                }
                if (diary.personalAdded() || diary.sharedAdded() || invoiceGiven) event.setCancelled(true);
                if (diary.sharedAdded()) {
                    refreshRuntimeCache();
                    Bukkit.broadcast(Component.text("§6[Перше поселення] §f" + player.getName() + (diary.sharedComplete()
                            ? " §eзавершив спільний щоденник!" : " §eдодав запис до спільного щоденника.")));
                }
                if (diary.personalAdded()) {
                    DialogueManager.FragmentDef fragment = frags.get(i);
                    rewardManager.giveOrDrop(player, rewardManager.createLoreBook(fragment.title(), "Колишній мешканець", fragment.text()));
                    player.sendMessage("§6✦ Знайдено: §f" + fragment.title());
                    player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1.0f, 1.1f);
                    if (diary.personalComplete()) {
                        rewardManager.giveOrDrop(player, rewardManager.createPastChronicle(frags));
                        player.sendMessage("§a✦ Особистий щоденник зібрано!");
                    }
                }
                return;
            }
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Monster)) return;
        Player killer = event.getEntity().getKiller();
        if (killer == null || !isEventRunning()) return;
        PersistenceManager.SettlementRecord set = cachedSettlement;
        if (set == null || !set.discovered() || set.centerX() == null || set.centerZ() == null) return;
        if (!event.getEntity().getWorld().getName().equalsIgnoreCase(config.worldName())) return;

        double dx = event.getEntity().getLocation().getX() - set.centerX();
        double dz = event.getEntity().getLocation().getZ() - set.centerZ();
        double maxR = config.settlementRadius() + 48.0;
        if (dx * dx + dz * dz > maxR * maxR) return;

        String phaseId = currentPhaseId();
        String mob = event.getEntity().getType().getKey().getKey();
        long time = event.getEntity().getWorld().getTime();
        boolean night = time >= 13000 && time < 23000;
        List<String> counters = new ArrayList<>();
        for (ContractDef c : contractManager.allContracts()) {
            if (!"HUNT".equals(c.type()) || !phaseManager.isPhaseUnlocked(phaseId, c.phase())) continue;
            if (!c.countsKill(mob, night)) continue;
            int goal = c.huntGoal();
            int progress = deliveryManager.recordHostileKill(killer.getUniqueId(), c.id(), goal, Instant.now());
            counters.add("§e" + c.titleUk() + ": §f" + progress + " / " + goal);
        }
        if (!counters.isEmpty()) {
            killer.sendActionBar(Component.text(String.join(" §8· ", counters)));
        }
    }

    private boolean isEventRunning() {
        ensureCacheFresh();
        return cachedLifecycle == EventLifecycleState.ACTIVE || cachedLifecycle == EventLifecycleState.PERSISTENT;
    }

    public JavaPlugin plugin() {
        return plugin;
    }

    public World getEventWorld() {
        return Bukkit.getWorld(config.worldName());
    }

    public PhaseManager phaseManager() {
        return phaseManager;
    }

    public ContractManager contractManager() {
        return contractManager;
    }

    public RewardManager rewardManager() {
        return rewardManager;
    }

    public ConstructionQueue constructionQueue() {
        return constructionQueue;
    }

    public SettlementLocator locator() {
        return locator;
    }

    public CoreProtectHook coreProtectHook() {
        return coreProtectHook;
    }
}
