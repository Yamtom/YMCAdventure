package me.yamtom.ymcadventure.core;

import java.time.Instant;
import java.util.Locale;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * GC-обізнаний сторож Java Heap пам'яті для середовищ із {@code -XX:+UseSerialGC}
 * та жорстким лімітом контейнера (3 GiB RSS).
 * <p>
 * Замінює наївний Skript-watchdog, який реагував на неприбране сміття Heap без
 * попереднього виклику {@link System#gc()}.
 */
public final class MemoryGuard implements CommandExecutor {

    private static final long BYTES_PER_MIB = 1024L * 1024L;

    public enum Decision {
        OK,
        SOFT_GC,
        WARN,
        CRITICAL
    }

    private final JavaPlugin plugin;
    private final Logger logger;
    private final boolean enabled;
    private final int checkIntervalSeconds;
    private final int gcThresholdMb;
    private final int gcCooldownSeconds;
    private final int warnMb;
    private final int restartMb;
    private final int requiredStrikes;
    private final int countdownSeconds;

    private BukkitTask checkTask;
    private BukkitTask countdownTask;

    private int strikes = 0;
    private boolean warned = false;
    private boolean restarting = false;
    private int secondsRemaining = 0;

    private long lastGcEpochSec = 0L;
    private long lastFreedMb = 0L;
    private int gcRuns = 0;

    public MemoryGuard(JavaPlugin plugin, ConfigurationSection cfg, Logger logger) {
        this.plugin = plugin;
        this.logger = logger;
        this.enabled = cfg == null || cfg.getBoolean("enabled", true);
        this.checkIntervalSeconds = Math.max(5, cfg == null ? 15 : cfg.getInt("check_interval_seconds", 15));
        this.gcThresholdMb = Math.max(256, cfg == null ? 1550 : cfg.getInt("gc_threshold_mb", 1550));
        this.gcCooldownSeconds = Math.max(15, cfg == null ? 90 : cfg.getInt("gc_cooldown_seconds", 90));
        this.warnMb = Math.max(this.gcThresholdMb, cfg == null ? 1850 : cfg.getInt("warn_mb", 1850));
        this.restartMb = Math.max(this.warnMb, cfg == null ? 2100 : cfg.getInt("restart_mb", 2100));
        this.requiredStrikes = Math.max(1, cfg == null ? 2 : cfg.getInt("required_strikes", 2));
        this.countdownSeconds = Math.max(5, cfg == null ? 30 : cfg.getInt("countdown_seconds", 30));
    }

    /**
     * Чиста функція оцінки стану пам'яті (для unit-тестів без Bukkit runtime).
     */
    public static Decision evaluateDecision(
            long usedMb,
            boolean canRunGc,
            int gcThresholdMb,
            int warnMb,
            int restartMb
    ) {
        if (usedMb >= restartMb) {
            return Decision.CRITICAL;
        }
        if (usedMb >= warnMb) {
            return Decision.WARN;
        }
        if (usedMb >= gcThresholdMb && canRunGc) {
            return Decision.SOFT_GC;
        }
        return Decision.OK;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void start() {
        if (!enabled || checkTask != null) {
            return;
        }
        long periodTicks = checkIntervalSeconds * 20L;
        checkTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, periodTicks, periodTicks);
        logger.info("MemoryGuard активовано (інтервал " + checkIntervalSeconds + "s, GC " + gcThresholdMb
                + " MiB, WARN " + warnMb + " MiB, post-GC рестарт " + restartMb
                + " MiB, strikes " + requiredStrikes + ", відлік " + countdownSeconds + "s).");
    }

    public void stop() {
        if (checkTask != null) {
            checkTask.cancel();
            checkTask = null;
        }
        cancelCountdownInternal();
    }

    private void tick() {
        if (restarting) {
            return;
        }
        long nowSec = Instant.now().getEpochSecond();
        boolean canRunGc = (nowSec - lastGcEpochSec) >= gcCooldownSeconds;
        long usedBefore = usedHeapMb();
        boolean gcRanThisTick = false;
        long usedAfter = usedBefore;

        if (usedBefore >= gcThresholdMb && canRunGc) {
            usedAfter = runGcAndMeasure(nowSec, usedBefore, usedBefore >= warnMb);
            gcRanThisTick = true;
        }

        Decision decision = evaluateDecision(usedAfter, false, gcThresholdMb, warnMb, restartMb);
        if (decision == Decision.CRITICAL) {
            if (!gcRanThisTick) {
                usedAfter = runGcAndMeasure(nowSec, usedAfter, true);
                decision = evaluateDecision(usedAfter, false, gcThresholdMb, warnMb, restartMb);
            }
            if (decision == Decision.CRITICAL) {
                strikes++;
                logger.warning("MemoryGuard: критичний post-GC Heap " + usedAfter + " MiB >= "
                        + restartMb + " MiB (перевірка " + strikes + "/" + requiredStrikes + ").");
                if (strikes >= requiredStrikes) {
                    startRestartCountdown(usedAfter);
                }
                return;
            }
        }

        strikes = 0;
        if (decision == Decision.WARN) {
            if (!warned) {
                warned = true;
                logger.warning("MemoryGuard: високе використання Heap після GC: " + usedAfter
                        + " MiB (поріг рестарту: " + restartMb + " MiB).");
            }
        } else {
            warned = false;
        }
    }

    private long runGcAndMeasure(long nowSec, long usedBefore, boolean alwaysLog) {
        System.gc();
        long usedAfter = usedHeapMb();
        long freed = usedBefore - usedAfter;
        lastGcEpochSec = nowSec;
        lastFreedMb = Math.max(0L, freed);
        gcRuns++;
        if (alwaysLog || freed >= 50L) {
            logger.info("MemoryGuard GC #" + gcRuns + ": " + usedBefore + " MiB -> " + usedAfter
                    + " MiB (звільнено " + lastFreedMb + " MiB).");
        }
        return usedAfter;
    }

    private void startRestartCountdown(long usedMb) {
        if (restarting) {
            return;
        }
        restarting = true;
        secondsRemaining = countdownSeconds;

        broadcast("");
        broadcast("§c§l[YMC MemoryGuard] §eКритичний рівень пам'яті після GC! §7(Heap: " + usedMb + " MiB)");
        broadcast("§7Збереження світу та безпечне перезавантаження через §c" + countdownSeconds + " сек.§7");
        broadcast("§7Адмін може скасувати командою: §e/memcancel");
        broadcast("");
        logger.warning("MemoryGuard: запуск save-all flush та відліку перезавантаження (" + countdownSeconds
                + "s), Heap=" + usedMb + " MiB.");
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all flush");

        countdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!restarting) {
                cancelCountdownInternal();
                return;
            }
            secondsRemaining--;
            if (secondsRemaining == 10) {
                broadcast("§c§l[YMC MemoryGuard] §eПерезавантаження через §c10 секунд§e! Збереження світу...");
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all flush");
            } else if (secondsRemaining <= 5 && secondsRemaining > 1) {
                broadcast("§c§l[YMC MemoryGuard] §c" + secondsRemaining + "...");
            } else if (secondsRemaining == 1) {
                broadcast("§c§l[YMC MemoryGuard] §c1! Фінальне збереження...");
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "save-all flush");
            } else if (secondsRemaining <= 0) {
                logger.warning("MemoryGuard: виконую безпечний restart сервера.");
                cancelCountdownInternal();
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "restart");
            }
        }, 20L, 20L);
    }

    private void cancelCountdownInternal() {
        if (countdownTask != null) {
            countdownTask.cancel();
            countdownTask = null;
        }
        restarting = false;
        secondsRemaining = 0;
    }

    private static long usedHeapMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / BYTES_PER_MIB;
    }

    private static long allocatedHeapMb() {
        return Runtime.getRuntime().totalMemory() / BYTES_PER_MIB;
    }

    private static long maxHeapMb() {
        return Runtime.getRuntime().maxMemory() / BYTES_PER_MIB;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        switch (name) {
            case "mem" -> sendStatus(sender);
            case "memgc" -> handleManualGc(sender);
            case "memcancel" -> handleCancel(sender);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void sendStatus(CommandSender sender) {
        long used = usedHeapMb();
        long allocated = allocatedHeapMb();
        long max = maxHeapMb();
        double usedGiB = Math.round((used / 1024.0) * 100.0) / 100.0;
        sender.sendMessage("§8----------------------------------------");
        sender.sendMessage("§6§lYMC MemoryGuard §8(" + (enabled ? "§aактивний" : "§cвимкнений") + "§8)");
        sender.sendMessage("  §7Heap використано: §e" + used + " MiB §7(" + usedGiB + " GiB)");
        sender.sendMessage("  §7Heap виділено / макс: §f" + allocated + " / " + max + " MiB");
        sender.sendMessage("  §7Поріг GC: §a" + gcThresholdMb + " MiB §8(cooldown " + gcCooldownSeconds + "s)");
        sender.sendMessage("  §7Поріг WARN: §e" + warnMb + " MiB");
        sender.sendMessage("  §7Post-GC рестарт: §c" + restartMb + " MiB §8(відлік " + countdownSeconds + "s)");
        sender.sendMessage("  §7Критичних перевірок: §f" + strikes + " / " + requiredStrikes);
        sender.sendMessage("  §7Активний рестарт: " + (restarting ? "§cтак (" + secondsRemaining + "s)" : "§7ні"));
        sender.sendMessage("  §7GC-циклів виконано: §f" + gcRuns + " §8(останнє звільнення: " + lastFreedMb + " MiB)");
        sender.sendMessage("§8----------------------------------------");
    }

    private void handleManualGc(CommandSender sender) {
        long before = usedHeapMb();
        long after = runGcAndMeasure(Instant.now().getEpochSecond(), before, true);
        long freed = Math.max(0L, before - after);
        sender.sendMessage("§a[YMC MemoryGuard] §7GC виконано: §e" + before + " MiB §7-> §a" + after
                + " MiB §7(звільнено §f" + freed + " MiB§7).");
    }

    private void handleCancel(CommandSender sender) {
        if (restarting) {
            cancelCountdownInternal();
            strikes = 0;
            broadcast("§a[YMC MemoryGuard] §7Автоперезавантаження скасовано адміністратором.");
            logger.info("MemoryGuard: відлік перезавантаження скасовано (" + sender.getName() + ").");
        } else {
            sender.sendMessage("§7Активного відліку перезавантаження зараз немає.");
        }
    }

    private static void broadcast(String legacyMessage) {
        Bukkit.broadcast(LegacyComponentSerializer.legacySection().deserialize(legacyMessage));
    }
}
