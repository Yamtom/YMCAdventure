package me.yamtom.ymcadventure.commands;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import me.yamtom.ymcadventure.contracts.ContractDef;
import me.yamtom.ymcadventure.core.EventLifecycleState;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.PhaseDef;
import me.yamtom.ymcadventure.events.FirstSettlementModule;
import me.yamtom.ymcadventure.settlements.SettlementState;

/**
 * Команда гравця {@code /settlement [journal|rewards|vote <назва>]}.
 * Дотримується дієгетичного стилю — не показує гравцям приховані відсотки чи лічильники ресурсів.
 */
public final class SettlementCommand implements CommandExecutor, TabCompleter {

    private static final DateTimeFormatter KYIV_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final PersistenceManager persistence;
    private final FirstSettlementModule module;

    public SettlementCommand(PersistenceManager persistence, FirstSettlementModule module) {
        this.persistence = persistence;
        this.module = module;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            showOverview(sender);
            return true;
        }
        return switch (args[0].toLowerCase()) {
            case "journal" -> {
                showJournal(sender);
                yield true;
            }
            case "rewards" -> {
                claimRewards(sender);
                yield true;
            }
            case "vote" -> {
                handleVote(sender, args);
                yield true;
            }
            default -> {
                sender.sendMessage("§eВикористання: §f/settlement [journal|rewards|vote <назва>]");
                yield true;
            }
        };
    }

    private void showOverview(CommandSender sender) {
        PersistenceManager.EventStateRecord state = persistence.loadEventState(module.id()).orElse(null);
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);

        if (state == null || state.lifecycleState() == EventLifecycleState.SCHEDULED) {
            String startStr = module.config().startInstant().atZone(module.config().timezone()).format(KYIV_FMT);
            sender.sendMessage("§6§lПерше поселення §7— історія ще попереду.");
            sender.sendMessage("§7Старт експедиції: §f" + startStr + " (Kyiv)");
            return;
        }
        if (state.lifecycleState() == EventLifecycleState.PAUSED) {
            sender.sendMessage("§eЕкспедиція тимчасово призупинена адміністратором.");
            return;
        }

        PhaseDef phase = module.phaseManager().byId(state.currentPhaseId()).orElse(module.phaseManager().firstPhase());
        String name = (set != null && set.name() != null && !set.name().isBlank()) ? set.name() : "Покинутий форпост";
        sender.sendMessage("§6§l«" + name + "»");
        if (state.lifecycleState() == EventLifecycleState.PERSISTENT) {
            if (module.isSettlementFullyRestored()) {
                sender.sendMessage("§7Стан: §aПовністю відбудовано · постійний центр світу");
            } else {
                sender.sendMessage("§7Стан: §aЗасновано §8· майстри фоново завершують останні споруди (дошка контрактів відкрита)");
            }
        } else {
            sender.sendMessage("§7Поточна віха: §e" + phase.titleUk());
        }
        if (set != null && set.discovered() && set.centerX() != null && set.centerZ() != null) {
            sender.sendMessage("§7Орієнтир форпосту: §fX: " + set.centerX() + ", Z: " + set.centerZ());
        } else {
            sender.sendMessage("§7Форпост ще чекає на першого першопрохідця.");
        }
        sender.sendMessage("§8Підкоманди: /settlement journal · /settlement rewards"
                + (state.lifecycleState() == EventLifecycleState.ACTIVE ? " · /settlement vote <назва>" : ""));
    }

    private void showJournal(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ця команда доступна лише для гравців.");
            return;
        }
        UUID uuid = player.getUniqueId();
        player.sendMessage("§6§lМій журнал поселення");
        player.sendMessage("§7• Виконані контракти: §f" + persistence.countPlayerCompletions(uuid));

        PersistenceManager.SettlementRecord set = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID).orElse(null);
        if (set == null || !set.discovered() || set.centerX() == null || set.centerZ() == null) {
            player.sendMessage("§7• Спершу знайдіть покинутий форпост: орієнтир є у старому листі.");
            return;
        }

        Set<String> found = persistence.loadQuestProgress(uuid, "a_forgotten_history")
                .map(r -> JsonMini.readStringSet(r.fragmentsJson())).orElse(Set.of());
        player.sendMessage("§7• Фрагменти щоденника: §f" + found.size() + " / 3");
        String[] places = {"біля криниці", "у сторожовій вежі", "на складі"};
        for (int i = 0; i < places.length; i++) {
            if (!found.contains("frag_" + (i + 1))) {
                player.sendMessage("§8    пошукайте в бочці чи скрині " + places[i]);
            }
        }

        String phaseId = persistence.loadEventState(module.id())
                .map(PersistenceManager.EventStateRecord::currentPhaseId)
                .orElse(module.phaseManager().firstPhase().id());
        if (module.phaseManager().isPhaseUnlocked(phaseId, "first_hearth")
                && persistence.getLastCompletionTime(uuid, "the_missing_supplies") == null) {
            player.sendMessage("§7• Зниклі припаси: §fнакладна в бочці на руїнах складу, віддати Інтенданту");
        }

        World world = module.getEventWorld();
        for (ContractDef c : module.contractManager().allContracts()) {
            if (!module.phaseManager().isPhaseUnlocked(phaseId, c.phase())) continue;
            var quest = persistence.loadQuestProgress(uuid, c.id());
            if ("HUNT".equals(c.type())) {
                int progress = quest.map(PersistenceManager.QuestProgressRecord::progress).orElse(0);
                player.sendMessage("§7• " + c.titleUk() + ": §f" + progress + " / " + c.huntGoal()
                        + (c.nightOnly() ? " §8(вночі)" : ""));
            } else if (c.site() != null && world != null) {
                Long last = persistence.getLastCompletionTime(uuid, c.id());
                boolean reached = quest.map(PersistenceManager.QuestProgressRecord::completed).orElse(false);
                int[] t = c.site().target(set.centerX(), set.centerZ(), world.getWorldBorder().getSize());
                String status = reached ? "поверніться по винагороду"
                        : last != null && Instant.now().getEpochSecond() < last + c.cooldownHours() * 3600L
                        ? "виконано, зачекайте" : "X: " + t[0] + ", Z: " + t[1];
                player.sendMessage("§7• " + c.titleUk() + ": §f" + status);
            }
        }
        player.sendMessage("§7• Замовлення приймають жителі поселення: клацніть по них.");
    }

    private void claimRewards(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ця команда доступна лише для гравців.");
            return;
        }
        // Інакше хроніку забрали б у перші дні: з неповним списком учасників і без шансу оновити
        EventLifecycleState lifecycle = persistence.loadEventState(module.id())
                .map(PersistenceManager.EventStateRecord::lifecycleState).orElse(EventLifecycleState.SCHEDULED);
        if (lifecycle != EventLifecycleState.EPILOGUE && lifecycle != EventLifecycleState.PERSISTENT) {
            player.sendMessage("§eНагороди Засновників вручать після заснування поселення, з 3 лютого.");
            return;
        }
        int thresh = module.config().participationThreshold();
        if (!module.rewardManager().isEligibleForFounderRewards(player.getUniqueId())) {
            int done = persistence.countPlayerCompletions(player.getUniqueId());
            player.sendMessage("§eПам'ятні нагороди Засновників відкриваються після §f" + thresh
                    + " §eконтрактів (у тебе зараз: §f" + done + "§e).");
            return;
        }
        List<String> granted = module.rewardManager().claimFounderRewards(
                player, module.getEventWorld(), module.isSettlementFullyRestored());
        if (granted.isEmpty()) {
            player.sendMessage("§7Ти вже отримав усі пам'ятні нагороди Засновника!");
        } else {
            player.sendMessage("§a✦ Отримано пам'ятні нагороди: §f" + String.join(", ", granted));
        }
    }

    private void handleVote(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ця команда доступна лише для гравців.");
            return;
        }
        EventLifecycleState lifecycle = persistence.loadEventState(module.id())
                .map(PersistenceManager.EventStateRecord::lifecycleState).orElse(EventLifecycleState.SCHEDULED);
        if (lifecycle == EventLifecycleState.EPILOGUE || lifecycle == EventLifecycleState.PERSISTENT) {
            String chosen = persistence.loadSettlement(SettlementState.DEFAULT_SETTLEMENT_ID)
                    .map(PersistenceManager.SettlementRecord::name).orElse(null);
            player.sendMessage("§eГолосування завершено"
                    + (chosen == null || chosen.isBlank() ? "." : ": поселення називається §f«" + chosen + "»§e."));
            return;
        }
        if (args.length < 2) {
            Map<String, Integer> tally = persistence.tallyNameVotes();
            player.sendMessage("§6Голосування за назву поселення: §f/settlement vote <назва>");
            if (!tally.isEmpty()) {
                tally.entrySet().stream().limit(5).forEach(e ->
                        player.sendMessage("§7  • §f" + e.getKey() + " §8(" + e.getValue() + ")"));
            }
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.length; i++) {
            if (i > 1) sb.append(' ');
            sb.append(args[i]);
        }
        String clean = sb.toString().replaceAll("[^\\p{L}\\p{N} '\\-]", "").trim();
        if (clean.length() < 3 || clean.length() > 24) {
            player.sendMessage("§cНазва має містити від 3 до 24 символів (літери, цифри, пробіли).");
            return;
        }
        persistence.recordNameVote(player.getUniqueId(), clean, Instant.now().getEpochSecond());
        player.sendMessage("§a✦ Твій голос за назву §f«" + clean + "» §aзараховано!");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("journal", "rewards", "vote").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    .toList();
        }
        return List.of();
    }
}
