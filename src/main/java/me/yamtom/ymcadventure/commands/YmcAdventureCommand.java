package me.yamtom.ymcadventure.commands;

import java.time.format.DateTimeFormatter;
import me.yamtom.ymcadventure.core.EventLifecycleState;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.PhaseDef;
import me.yamtom.ymcadventure.events.FirstSettlementModule;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Публічна команда {@code /ymcadventure} — версія плагіна, карта світу та короткий статус події.
 */
public final class YmcAdventureCommand implements CommandExecutor {

    private static final DateTimeFormatter KYIV_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final JavaPlugin plugin;
    private final PersistenceManager persistence;
    private final FirstSettlementModule module;
    private final String mapUrl;

    public YmcAdventureCommand(
            JavaPlugin plugin,
            PersistenceManager persistence,
            FirstSettlementModule module,
            String mapUrl
    ) {
        this.plugin = plugin;
        this.persistence = persistence;
        this.module = module;
        this.mapUrl = mapUrl;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage("§6YMC Adventure v" + plugin.getPluginMeta().getVersion());
        sender.sendMessage("§7Карта світу: §b" + mapUrl);

        if (module != null) {
            PersistenceManager.EventStateRecord state = persistence.loadEventState(module.id()).orElse(null);
            if (state == null || state.lifecycleState() == EventLifecycleState.SCHEDULED) {
                String start = module.config().startInstant().atZone(module.config().timezone()).format(KYIV_FMT);
                sender.sendMessage("§7Подія «" + module.displayName() + "»: старт §f" + start + " (Europe/Kyiv)");
            } else if (state.lifecycleState() == EventLifecycleState.PAUSED) {
                sender.sendMessage("§7Подія «" + module.displayName() + "»: §eтимчасово призупинена");
            } else {
                PhaseDef phase = module.phaseManager().byId(state.currentPhaseId())
                        .orElse(module.phaseManager().firstPhase());
                sender.sendMessage("§7Подія «" + module.displayName() + "»: §e" + phase.titleUk()
                        + " §8(команда /settlement)");
            }
        }
        return true;
    }
}
