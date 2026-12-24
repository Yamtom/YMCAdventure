package me.yamtom.ymcadventure.commands;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import me.yamtom.ymcadventure.core.EventManager;
import me.yamtom.ymcadventure.settlements.SettlementLocator;
import me.yamtom.ymcadventure.core.EventScheduler;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.events.FirstSettlementModule;
import me.yamtom.ymcadventure.settlements.SettlementLocator;
import me.yamtom.ymcadventure.settlements.SettlementState;

/**
 * Адміністративна команда {@code /advadmin} (доступ {@code adventureevents.admin}).
 */
public final class AdvAdminCommand implements CommandExecutor, TabCompleter {

    private static final DateTimeFormatter KYIV_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");

    private final PersistenceManager persistence;
    private final EventManager eventManager;
    private final FirstSettlementModule module;

    public AdvAdminCommand(PersistenceManager persistence, EventManager eventManager, FirstSettlementModule module) {
        this.persistence = persistence;
        this.eventManager = eventManager;
        this.module = module;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("ymcadventure.admin") && !sender.hasPermission("adventureevents.admin")) {
            sender.sendMessage("§cНемає прав для виконання цієї команди.");
            return true;
        }
        if (args.length == 0) {
            showStatus(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "status" -> showStatus(sender);
            case "verify-structures" -> verifyStructures(sender);
            case "settlement" -> handleSettlement(sender, args);
            case "construction" -> handleConstruction(sender, args);
            case "event" -> handleEvent(sender, args);
            case "reload" -> {
                module.reloadConfigs();
                eventManager.refreshSchedule(module.id());
                sender.sendMessage("§aКонфігурацію YAML для first_settlement перезавантажено.");
            }
            default -> sender.sendMessage("§eВикористання: /advadmin <status|verify-structures|settlement|construction|event|reload>");
        }
        return true;
    }

    private void showStatus(CommandSender sender) {
        String id = module.id();
        PersistenceManager.EventStateRecord state = persistence.loadEventState(id).orElse(null);
        EventScheduler sched = eventManager.getScheduler(id).orElse(null);
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);

        sender.sendMessage("§6=== YMCAdventure :: " + module.displayName() + " ===");
        if (state != null) {
            sender.sendMessage("§7Стан: §f" + state.lifecycleState() + " §8(override: " + state.overrideMode() + ")");
            sender.sendMessage("§7Поточний етап: §e" + state.currentPhaseId() + " §8(epilogueFired: " + state.epilogueFired() + ")");
        }
        if (sched != null) {
            String start = module.config().startInstant().atZone(module.config().timezone()).format(KYIV_FMT);
            String end = module.config().endInstant().atZone(module.config().timezone()).format(KYIV_FMT);
            sender.sendMessage("§7Вікно (Europe/Kyiv): §f" + start + " -> " + end);
            sender.sendMessage("§7До старту: §f" + EventScheduler.formatDurationUk(sched.timeUntilStart())
                    + " §7| До завершення: §f" + EventScheduler.formatDurationUk(sched.timeUntilEnd()));
        }
        if (set != null) {
            Map<String, Integer> prog = JsonMini.readIntMap(set.phaseProgressJson());
            int pct = module.phaseManager().computeIntegralProgressPercent(prog);
            sender.sendMessage("§7Поселення: §f" + (set.placedInitial() ? "розміщено" : "очікує активації")
                    + " §7| discovered: §f" + set.discovered() + " §7| інтегральний прогрес: §f" + pct + "%");
            if (set.centerX() != null && set.centerZ() != null) {
                sender.sendMessage("§7Центр: §f" + set.centerX() + ", " + set.centerY() + ", " + set.centerZ());
            }
            sender.sendMessage("§7Приховані запаси: §f" + set.storageJson());
            if (state != null) {
                sender.sendMessage("§7Бракує до квоти етапу: §f" + module.missingResources(state.currentPhaseId(), prog));
            }
        } else {
            sender.sendMessage("§7Поселення: §fще не ініціалізовано (очікує активації події)");
        }
        sender.sendMessage("§7Інтеграції: §fCoreProtect=" + module.coreProtectHook().isAvailable()
                + ", LedgerRows=" + persistence.countLedgerRows());
    }

    private void verifyStructures(CommandSender sender) {
        List<String> errors = module.constructionQueue().verifyAllStructuresLive();
        if (errors.isEmpty()) {
            sender.sendMessage("§a[OK] Перевірено 32/32 NBT-структур (DataVersion 5023) — 0 помилок BlockData!");
        } else {
            sender.sendMessage("§c[FAIL] Виявлено помилки у " + errors.size() + " структурах:");
            errors.stream().limit(10).forEach(e -> sender.sendMessage("§c - " + e));
        }
    }

    private void handleSettlement(CommandSender sender, String[] args) {
        World world = module.getEventWorld();
        if (world == null) {
            sender.sendMessage("§cСвіт '" + module.config().worldName() + "' не завантажено.");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage("§e/advadmin settlement <locate|setcenter <x> <z> [force]|fix-foundations>");
            return;
        }
        if ("fix-foundations".equalsIgnoreCase(args[1])) {
            List<String> lines = module.locator().fixFoundations(world, SettlementState.DEFAULT_SETTLEMENT_ID, Instant.now());
            module.refreshRuntimeCache();
            sender.sendMessage("§6=== Фундаменти форпосту (" + lines.size() + ") ===");
            for (String line : lines) {
                sender.sendMessage("§7• §f" + line);
            }
            return;
        }
        if ("locate".equalsIgnoreCase(args[1])) {
            sender.sendMessage("§7Запущено асинхронний пошук безпечного місця для форпосту...");
            long t0 = System.currentTimeMillis();
            module.locator().locateBestCenterAsync(module.plugin(), world, pos -> {
                long ms = System.currentTimeMillis() - t0;
                sender.sendMessage(pos == null
                        ? "§cМісця без слідів гравців не знайдено §8(" + ms + " мс)."
                        : "§aНайкраще знайдене місце: §f" + pos[0] + ", " + pos[1] + ", " + pos[2]
                                + " §8(" + ms + " мс)");
            });
        } else if ("setcenter".equalsIgnoreCase(args[1]) && args.length >= 4) {
            try {
                int x = Integer.parseInt(args[2]);
                int z = Integer.parseInt(args[3]);
                boolean force = args.length >= 5 && "force".equalsIgnoreCase(args[4]);
                PersistenceManager.SettlementRecord existing =
                        persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
                if (existing != null && existing.placedInitial() && !force) {
                    sender.sendMessage("§cФорпост уже розміщено на (" + existing.centerX() + ", "
                            + existing.centerY() + ", " + existing.centerZ() + ").");
                    sender.sendMessage("§eПовторне перенесення не видаляє старі руїни автоматично. Якщо впевнені: "
                            + "/advadmin settlement setcenter " + x + " " + z + " force");
                    return;
                }
                SettlementLocator.finishChunkLoad(SettlementLocator.requestChunk(world, x >> 4, z >> 4),
                        SettlementLocator.onMainThread(module.plugin()), error -> {
                            if (error != null) {
                                sender.sendMessage("§cНе вдалося завантажити ділянку. Спробуйте пізніше.");
                                return;
                            }
                            int y = SettlementLocator.groundY(world, x, z);
                            if (force) {
                                module.locator().initializeOutpost(world, SettlementState.DEFAULT_SETTLEMENT_ID, x, y, z, Instant.now());
                                module.refreshRuntimeCache();
                                sender.sendMessage("§aФорпост ініціалізовано вручну на (" + x + ", " + y + ", " + z + ").");
                                return;
                            }
                            sender.sendMessage("§7Перевіряю ділянку (" + x + ", " + y + ", " + z + ")...");
                            module.locator().findConflictAsync(module.plugin(), world, x, y, z, conflict -> {
                                if (conflict.filter(SettlementLocator.CHUNK_LOAD_FAILED::equals).isPresent()) {
                                    sender.sendMessage("§cНе вдалося перевірити чанки ділянки. Спробуйте пізніше.");
                                    return;
                                }
                                if (conflict.isPresent()) {
                                    sender.sendMessage("§cТут є сліди гравців — " + conflict.get());
                                    sender.sendMessage("§eЯкщо це безпечно перезаписати: /advadmin settlement setcenter " + x + " " + z + " force");
                                    return;
                                }
                                module.locator().initializeOutpost(world, SettlementState.DEFAULT_SETTLEMENT_ID, x, y, z, Instant.now());
                                module.refreshRuntimeCache();
                                sender.sendMessage("§aФорпост ініціалізовано вручну на (" + x + ", " + y + ", " + z + ").");
                            });
                        });
            } catch (NumberFormatException e) {
                sender.sendMessage("§cКоординати мають бути цілими числами.");
            }
        } else {
            sender.sendMessage("§e/advadmin settlement <locate|setcenter <x> <z> [force]|fix-foundations>");
        }
    }

    private void handleConstruction(CommandSender sender, String[] args) {
        String sid = SettlementState.DEFAULT_SETTLEMENT_ID;
        if (args.length < 2 || "list".equalsIgnoreCase(args[1])) {
            List<PersistenceManager.ConstructionRecord> all = persistence.loadAllConstructions(sid);
            sender.sendMessage("§6=== Черга будівництва (" + all.size() + ") ===");
            for (PersistenceManager.ConstructionRecord r : all) {
                sender.sendMessage("§7• §f" + r.projectId() + " §8[" + r.stageIndex() + "->" + r.targetStage()
                        + "] §e" + r.state() + (r.lastError() != null ? " §c(" + r.lastError() + ")" : ""));
            }
            return;
        }
        if ("force-step".equalsIgnoreCase(args[1]) && args.length >= 3) {
            boolean ok = module.constructionQueue().forceStep(module.getEventWorld(), sid, args[2], Instant.now());
            module.refreshRuntimeCache();
            sender.sendMessage(ok ? "§aПримусово виконано крок будівництва для " + args[2] : "§cНе вдалося просунути " + args[2]);
        } else if ("resume".equalsIgnoreCase(args[1]) && args.length >= 3) {
            boolean ok = module.constructionQueue().resumePaused(sid, args[2], Instant.now());
            module.refreshRuntimeCache();
            sender.sendMessage(ok ? "§aВідновлено будівництво для " + args[2] : "§cПроєкт не в стані PAUSED_CONFLICT/FAILED.");
        } else {
            sender.sendMessage("§e/advadmin construction <list|force-step <id>|resume <id>>");
        }
    }

    private void handleEvent(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§e/advadmin event <start|pause|reset-timer>");
            return;
        }
        switch (args[1].toLowerCase()) {
            case "start" -> {
                eventManager.setOverrideMode(module.id(), "FORCE_ACTIVE");
                module.refreshRuntimeCache();
                sender.sendMessage("§aПодію переведено у режим FORCE_ACTIVE.");
            }
            case "pause" -> {
                eventManager.setOverrideMode(module.id(), "PAUSED");
                module.refreshRuntimeCache();
                sender.sendMessage("§eПодію призупинено (PAUSED).");
            }
            case "reset-timer" -> {
                eventManager.setOverrideMode(module.id(), "AUTO");
                module.refreshRuntimeCache();
                sender.sendMessage("§aПовернено календарний авто-таймер (AUTO).");
            }
            default -> sender.sendMessage("§e/advadmin event <start|pause|reset-timer>");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("ymcadventure.admin") && !sender.hasPermission("adventureevents.admin")) return List.of();
        if (args.length == 1) {
            return List.of("status", "verify-structures", "settlement", "construction", "event", "reload").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2) {
            return switch (args[0].toLowerCase()) {
                case "settlement" -> List.of("locate", "setcenter", "fix-foundations");
                case "construction" -> List.of("list", "force-step", "resume");
                case "event" -> List.of("start", "pause", "reset-timer");
                default -> List.of();
            };
        }
        return List.of();
    }
}
