package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import java.util.function.Function;
import java.util.function.Supplier;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import me.yamtom.ymcadventure.core.PhaseManager;
import me.yamtom.ymcadventure.core.EventLifecycleState;
import me.yamtom.ymcadventure.core.PersistenceManager.EventStateRecord;

/**
 * Bedrock-сумісний інтерфейс здачі контрактів (звичайна скриня 54 слоти, без ресурспаків).
 * Захищено від дюпів (скасування всіх {@code SHIFT_CLICK}, {@code DRAG}, {@code NUMBER_KEY}).
 */
public final class ContractGui implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private ContractManager contractManager;
    private final DeliveryManager deliveryManager;
    private PhaseManager phaseManager;
    private final Function<String, List<String>> resourceStatus;
    private final Function<String, List<String>> constructionStatus;
    private final Function<String, Set<String>> missingResourceKeys;
    private final Supplier<EventStateRecord> eventState;
    private int generation;
    private final Map<UUID, Map<Integer, String>> openSlotMap = new HashMap<>();

    public record NpcSpeech(String speakerName, String quote, String hint) {}

    private record BoardHolder(String npcRole, String phaseId, int generation, NpcSpeech speech) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    public ContractGui(ContractManager contractManager, DeliveryManager deliveryManager, PhaseManager phaseManager,
                       Function<String, List<String>> resourceStatus, Function<String, List<String>> constructionStatus,
                       Function<String, Set<String>> missingResourceKeys, Supplier<EventStateRecord> eventState) {
        this.eventState = eventState;
        this.constructionStatus = constructionStatus;
        this.resourceStatus = resourceStatus;
        this.missingResourceKeys = missingResourceKeys;
        this.contractManager = contractManager;
        this.deliveryManager = deliveryManager;
        this.phaseManager = phaseManager;
    }

    public void reloadDependencies(ContractManager contractManager, PhaseManager phaseManager) {
        generation++;
        this.contractManager = contractManager;
        this.phaseManager = phaseManager;
    }

    public void open(Player player, String currentPhaseId, String npcFilter, String titleUk) {
        open(player, currentPhaseId, npcFilter, titleUk, null);
    }

    public void open(Player player, String currentPhaseId, String npcFilter, String titleUk, NpcSpeech speech) {
        List<ContractDef> available = contractManager.availableForPhase(phaseManager, currentPhaseId, npcFilter);
        if (available.isEmpty()) {
            player.sendMessage("§7Зараз немає активних замовлень. Повернися пізніше!");
            return;
        }
        Inventory inv = Bukkit.createInventory(new BoardHolder(
                npcFilter == null ? "all" : npcFilter, currentPhaseId, generation, speech), 54,
                LEGACY.deserialize("§8" + titleUk));
        Map<Integer, String> slots = fill(inv, player, available, currentPhaseId, speech);
        // Запис після відкриття: закриття попередньої дошки інакше стер би його
        player.openInventory(inv);
        openSlotMap.put(player.getUniqueId(), slots);
    }

    private Map<Integer, String> fill(Inventory inv, Player player, List<ContractDef> available,
                                       String currentPhaseId, NpcSpeech speech) {
        inv.clear();
        Map<Integer, String> slotToContract = new HashMap<>();
        long now = Instant.now().getEpochSecond();

        if (speech != null) {
            List<String> speechLore = new ArrayList<>();
            List<String> wrapped = wrapText(speech.quote(), 34);
            for (int i = 0; i < wrapped.size(); i++) {
                String prefix = i == 0 ? "§f«" : "§f";
                String suffix = i == wrapped.size() - 1 ? "»" : "";
                speechLore.add(prefix + wrapped.get(i) + suffix);
            }
            if (speech.hint() != null && !speech.hint().isBlank()) {
                speechLore.add("");
                for (String hl : wrapText(speech.hint(), 34)) {
                    speechLore.add("§7" + hl);
                }
            }
            inv.setItem(3, RewardManager.namedItem(Material.BOOK, speech.speakerName(), speechLore));
        }

        if (!phaseManager.epiloguePhase().id().equals(currentPhaseId)) {
            inv.setItem(4, RewardManager.namedItem(Material.PAPER, "§eПотреби поселення",
                    resourceStatus.apply(currentPhaseId)));
        }

        List<String> projects = constructionStatus.apply(currentPhaseId);
        if (!projects.isEmpty()) {
            inv.setItem(5, RewardManager.namedItem(Material.OAK_SIGN, "§eСтан будівництва", projects));
        }

        Set<String> needed = phaseManager.epiloguePhase().id().equals(currentPhaseId)
                ? Set.of()
                : missingResourceKeys.apply(currentPhaseId);
        List<ContractDef> ordered = ContractManager.sortForBoard(available, phaseManager, currentPhaseId, needed);

        int slot = 10;
        for (ContractDef c : ordered) {
            if (slot == 17 || slot == 18) slot = 19;
            if (slot == 26 || slot == 27) slot = 28;
            if (slot == 35 || slot == 36) slot = 37;
            if (slot >= 44) break;

            inv.setItem(slot, icon(player, c, now, needed));
            slotToContract.put(slot, c.id());
            slot++;
        }
        return slotToContract;
    }

    /** Значок замовлення: лише «що маєш / що треба», нагорода й одна дія. */
    private ItemStack icon(Player player, ContractDef c, long now, Set<String> neededResources) {
        UUID uuid = player.getUniqueId();
        long wait = deliveryManager.secondsUntilReady(uuid, c, now);
        boolean ready = wait == 0;
        boolean suppliesNeeded = wait != Long.MAX_VALUE
                && c.storageEffects().keySet().stream().anyMatch(neededResources::contains);
        List<Component> lore = new ArrayList<>();
        if (suppliesNeeded) {
            lore.add(line("§e★ Потрібно для поточного етапу"));
        }

        if (c.site() != null) {
            boolean reached = deliveryManager.expeditionReached(uuid, c);
            int[] t = deliveryManager.expeditionTarget(player, c.site());
            if (wait == 0) {
                ready = reached;
                lore.add(line(reached ? "§a✔ Місце знайдено" : t == null ? "§c✖ Дорога ще невідома"
                        : "§c✖ Дійти: §fX " + t[0] + ", Z " + t[1]));
                if (!reached) lore.add(line("§7Там клацни табличку (повторно — з папером)"));
            }
        }
        if (c.nightOnly()) lore.add(line("§7Лише вночі"));
        if (!c.mobs().isEmpty()) {
            Component targets = line("§7Цілі: ");
            for (int i = 0; i < c.mobs().size(); i++) {
                if (i > 0) targets = targets.append(line("§7, "));
                targets = targets.append(Component.translatable("entity.minecraft." + c.mobs().get(i), NamedTextColor.GRAY));
            }
            lore.add(targets);
        }
        for (ContractDef.Requirement r : c.requirements()) {
            int have = r.isHunt() ? deliveryManager.huntProgress(uuid, c)
                    : deliveryManager.countMatching(player.getInventory(), r);
            int need = r.isHunt() ? r.huntHostiles() : r.amount();
            boolean enough = have >= need;
            if (wait == 0) ready &= enough;
            lore.add(line(enough ? "§a✔ " : "§c✖ ")
                    .append(r.isHunt() ? line("§fВорожі моби") : DeliveryManager.name(r))
                    .append(line(" §f" + Math.min(have, need) + "/" + need)));
        }
        for (ContractDef.RewardItem rw : c.rewards()) {
            lore.add(line("§6+ " + rw.amount() + " ").append(DeliveryManager.name(rw.material(), NamedTextColor.GOLD)));
        }
        if (wait == Long.MAX_VALUE) lore.add(line("§7Виконано"));
        else if (wait > 0) lore.add(line("§7⏳ ще " + DeliveryManager.duration(wait)));
        else if (ready) lore.add(line("§a» Клацни"));

        Material material = wait > 0 ? Material.CLOCK : iconMaterial(c);
        ItemStack stack = RewardManager.namedItem(material,
                (ready ? "§a" : suppliesNeeded ? "§e★ " : "§6") + c.titleUk(), null);
        ItemMeta meta = stack.getItemMeta();
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(ready);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        stack.setItemMeta(meta);
        return stack;
    }

    /** Підбирає наочну іконку контракту за реальною ціллю замість 3 шаблонних предметів. */
    static Material iconMaterial(ContractDef c) {
        if (c.site() != null) return Material.COMPASS;
        if ("HUNT".equals(c.type())) {
            if (c.mobs().contains("spider") || c.mobs().contains("cave_spider")) {
                return Material.COBWEB;
            }
            return Material.IRON_SWORD;
        }
        if (!c.requirements().isEmpty()) {
            ContractDef.Requirement r = c.requirements().get(0);
            if (r.isTag()) {
                return switch (r.materialTag()) {
                    case "minecraft:logs" -> Material.OAK_LOG;
                    case "minecraft:wool" -> Material.WHITE_WOOL;
                    case "minecraft:planks" -> Material.OAK_PLANKS;
                    default -> Material.OAK_LOG;
                };
            }
            if (DeliveryManager.COOKED_FOOD.equals(r.material())) return Material.COOKED_BEEF;
            if (DeliveryManager.INVOICE.equals(r.material())) return Material.PAPER;
            if (r.material() != null) {
                Material m = Material.matchMaterial(r.material());
                if (m != null) return m;
            }
        }
        return switch (c.category()) {
            case "SUPPLY" -> Material.BREAD;
            case "ADVENTURE" -> Material.IRON_SWORD;
            default -> Material.OAK_LOG;
        };
    }

    /** Розбиває українську фразу на рядки заданої максимальної довжини по словах. */
    static List<String> wrapText(String text, int maxChars) {
        if (text == null || text.isBlank()) return List.of();
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            if (!cur.isEmpty() && cur.length() + 1 + word.length() > maxChars) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (!cur.isEmpty()) cur.append(' ');
            cur.append(word);
        }
        if (!cur.isEmpty()) lines.add(cur.toString());
        return lines;
    }

    private static Component line(String legacy) {
        return LEGACY.deserialize(legacy).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BoardHolder board)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;

        Map<Integer, String> map = openSlotMap.get(player.getUniqueId());
        if (map == null) return;
        String contractId = map.get(event.getRawSlot());
        if (contractId == null) return;

        EventStateRecord live = eventState.get();
        String filter = "all".equals(board.npcRole()) ? null : board.npcRole();
        if (!acceptsClick(live, board.phaseId(), board.generation(), generation)
                || contractManager.availableForPhase(phaseManager, live.currentPhaseId(), filter).stream()
                        .noneMatch(contract -> contract.id().equals(contractId))) {
            player.sendMessage("§eЗамовлення змінилися або подію призупинено. Відкрийте дошку знову.");
            return;
        }

        contractManager.byId(contractId).ifPresent(def -> {
            DeliveryManager.DeliveryResult res = deliveryManager.tryComplete(player, def, Instant.now());
            player.sendMessage(res.messageUk());
            player.playSound(player.getLocation(),
                    res.success() ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f,
                    res.success() ? 1.2f : 0.8f);
            // Меню лишається відкритим: наступне замовлення — ще один клік
            if (res.success()) {
                openSlotMap.put(player.getUniqueId(), fill(event.getView().getTopInventory(), player,
                        contractManager.availableForPhase(phaseManager, board.phaseId(), filter),
                        board.phaseId(), board.speech()));
            }
        });
    }

    static boolean acceptsClick(EventStateRecord live, String openedPhase, int openedGeneration, int currentGeneration) {
        return live != null && openedGeneration == currentGeneration && openedPhase.equals(live.currentPhaseId())
                && (live.lifecycleState() == EventLifecycleState.ACTIVE || live.lifecycleState() == EventLifecycleState.PERSISTENT);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BoardHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof BoardHolder) {
            openSlotMap.remove(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        openSlotMap.remove(event.getPlayer().getUniqueId());
    }
}
