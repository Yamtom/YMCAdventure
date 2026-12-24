package me.yamtom;

import java.io.File;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import me.yamtom.ymcadventure.commands.AdvAdminCommand;
import me.yamtom.ymcadventure.commands.SettlementCommand;
import me.yamtom.ymcadventure.commands.YmcAdventureCommand;
import me.yamtom.ymcadventure.core.EventManager;
import me.yamtom.ymcadventure.core.LootrSoundFixListener;
import me.yamtom.ymcadventure.core.MemoryGuard;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.WelcomeListener;
import me.yamtom.ymcadventure.events.FirstSettlementModule;
import me.yamtom.ymcadventure.hooks.BlueMapHook;
import me.yamtom.ymcadventure.hooks.CoreProtectHook;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Єдиний плагін сервера {@code YMCAdventure} (Paper 26.3 / Java 25).
 * Поєднує інформаційну команду {@code /ymcadventure} та модульний рушій сезонних подій
 * із сабмодом {@code The First Settlement}.
 */
public final class YMCAdventure extends JavaPlugin {

    private PersistenceManager persistence;
    private EventManager eventManager;
    private FirstSettlementModule firstSettlement;
    private MemoryGuard memoryGuard;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        String dbFileName = getConfig().getString("database.file", "ymc_adventure.db");
        String mapUrl = getConfig().getString("map_url", "https://ymc.dynmap.me");
        File dbFile = new File(getDataFolder(), dbFileName);
        this.persistence = new PersistenceManager(dbFile, getLogger());
        this.persistence.open();

        this.eventManager = new EventManager(persistence, getLogger(), Clock.systemUTC());

        boolean useBlueMap = getConfig().getBoolean("integrations.bluemap_markers", true);
        boolean useCoreProtect = getConfig().getBoolean("integrations.coreprotect_check", true);
        BlueMapHook blueMapHook = new BlueMapHook(useBlueMap, getLogger());
        CoreProtectHook coreProtectHook = new CoreProtectHook(useCoreProtect, getLogger());

        List<String> enabledModules = getConfig().getStringList("enabled_modules");
        if (enabledModules.isEmpty() || enabledModules.contains("first_settlement")) {
            this.firstSettlement = new FirstSettlementModule(
                    this, persistence, eventManager, blueMapHook, coreProtectHook, getLogger());
            this.eventManager.register(firstSettlement);

            SettlementCommand settlementCmd = new SettlementCommand(persistence, firstSettlement);
            PluginCommand sc = Objects.requireNonNull(getCommand("settlement"));
            sc.setExecutor(settlementCmd);
            sc.setTabCompleter(settlementCmd);

            AdvAdminCommand adminCmd = new AdvAdminCommand(persistence, eventManager, firstSettlement);
            PluginCommand ac = Objects.requireNonNull(getCommand("advadmin"));
            ac.setExecutor(adminCmd);
            ac.setTabCompleter(adminCmd);
        }

        PluginCommand ymcCmd = Objects.requireNonNull(getCommand("ymcadventure"));
        ymcCmd.setExecutor(new YmcAdventureCommand(this, persistence, firstSettlement, mapUrl));

        WelcomeListener welcomeListener = new WelcomeListener(this, mapUrl);
        Bukkit.getPluginManager().registerEvents(welcomeListener, this);
        Objects.requireNonNull(getCommand("welcome")).setExecutor(welcomeListener);
        Bukkit.getPluginManager().registerEvents(new LootrSoundFixListener(), this);

        this.memoryGuard = new MemoryGuard(this, getConfig().getConfigurationSection("memory_guard"), getLogger());
        Objects.requireNonNull(getCommand("mem")).setExecutor(memoryGuard);
        Objects.requireNonNull(getCommand("memgc")).setExecutor(memoryGuard);
        Objects.requireNonNull(getCommand("memcancel")).setExecutor(memoryGuard);
        if (memoryGuard.isEnabled()) {
            memoryGuard.start();
        }

        long intervalSec = Math.max(10L, getConfig().getLong("database.scheduler_interval_seconds", 20L));
        long intervalTicks = intervalSec * 20L;
        Bukkit.getScheduler().runTaskTimer(this, () -> eventManager.tickAll(), intervalTicks, intervalTicks);

        getLogger().info("YMCAdventure v" + getPluginMeta().getVersion()
                + " запущено (Paper 26.3 / Java 25, SQLite WAL: " + dbFileName + ", інтервал таймера: " + intervalSec + "s).");
    }

    @Override
    public void onDisable() {
        if (memoryGuard != null) {
            memoryGuard.stop();
        }
        if (eventManager != null) {
            eventManager.shutdownAll();
        }
        if (persistence != null) {
            persistence.close();
        }
        getLogger().info("YMCAdventure v" + getPluginMeta().getVersion() + " коректно вимкнено (SQLite збережено).");
    }
}
