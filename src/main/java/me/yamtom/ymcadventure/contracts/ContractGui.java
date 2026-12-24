package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import java.util.function.Function;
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
    private final Map<UUID, Map<Integer, String>> openSlotMap = new HashMap<>();

    private record BoardHolder(String npcRole, String phaseId) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    public ContractGui(ContractManager contractManager, DeliveryManager deliveryManager, PhaseManager phaseManager,
                       Function<String, List<String>> resourceStatus, Function<String, List<String>> constructionStatus) {
        this.constructionStatus = constructionStatus;
        this.resourceStatus = resourceStatus;
        this.contractManager = contractManager;
        this.deliveryManager = deliveryManager;
        this.phaseManager = phaseManager;
    }

    public void reloadDependencies(ContractManager contractManager, PhaseManager phaseManager) {
        this.contractManager = contractManager;
        this.phaseManager = phaseManager;
    }

    public void open(Player player, String currentPhaseId, String npcFilter, String titleUk) {
        List<ContractDef> available = contractManager.availableForPhase(phaseManager, currentPhaseId, npcFilter);
        if (available.isEmpty()) {
            player.sendMessage("§7Зараз немає активних замовлень. Повернися пізніше!");
            return;
        }
        Inventory inv = Bukkit.createInventory(new BoardHolder(npcFilter == null ? "all" : npcFilter, currentPhaseId), 54,
                LEGACY.deserialize("§8" + titleUk));
        Map<Integer, String> slots = fill(inv, player, available, currentPhaseId);
        // Запис після відкриття: закриття попередньої дошки інакше стер би його
        player.openInventory(inv);
        openSlotMap.put(player.getUniqueId(), slots);
    }

    private Map<Integer, String> fill(Inventory inv, Player player, List<ContractDef> available,
                                       String currentPhaseId) {
        inv.clear();
        Map<Integer, String> slotToContract = new HashMap<>();
        long now = Instant.now().getEpochSecond();

        if (!phaseManager.epiloguePhase().id().equals(currentPhaseId)) {
            inv.setItem(4, RewardManager.namedItem(Material.PAPER, "§eПотреби поселення",
                    resourceStatus.apply(currentPhaseId)));
        }

        List<String> projects = constructionStatus.apply(currentPhaseId);
        if (!projects.isEmpty()) {
            inv.setItem(5, RewardManager.namedItem(Material.OAK_SIGN, "§eСтан будівництва", projects));
        }

        int slot = 10;
        for (ContractDef c : available) {
            if (slot == 17 || slot == 18) slot = 19;
            if (slot == 26 || slot == 27) slot = 28;
            if (slot == 35 || slot == 36) slot = 37;
            if (slot >= 44) break;

            inv.setItem(slot, icon(player, c, now));
            slotToContract.put(slot, c.id());
            slot++;
        }
        return slotToContract;
    }

    /** Значок замовлення: лише «що маєш / що треба», нагорода й одна дія. */
    private ItemStack icon(Player player, ContractDef c, long now) {
        UUID uuid = player.getUniqueId();
        long wait = deliveryManager.secondsUntilReady(uuid, c, now);
        boolean ready = wait == 0;
        List<Component> lore = new ArrayList<>();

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

        Material material = wait > 0 ? Material.CLOCK : switch (c.category()) {
            case "SUPPLY" -> Material.BREAD;
            case "ADVENTURE" -> Material.IRON_SWORD;
            default -> Material.OAK_LOG;
        };
        ItemStack stack = RewardManager.namedItem(material, (ready ? "§a" : "§6") + c.titleUk(), null);
        ItemMeta meta = stack.getItemMeta();
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(ready);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        stack.setItemMeta(meta);
        return stack;
    }

    private static Component line(String legacy) {
        return LEGACY.deserialize(legacy).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof BoardHolder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;

        Map<Integer, String> map = openSlotMap.get(player.getUniqueId());
        if (map == null) return;
        String contractId = map.get(event.getRawSlot());
        if (contractId == null) return;

        contractManager.byId(contractId).ifPresent(def -> {
            DeliveryManager.DeliveryResult res = deliveryManager.tryComplete(player, def, Instant.now());
            player.sendMessage(res.messageUk());
            player.playSound(player.getLocation(),
                    res.success() ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f,
                    res.success() ? 1.2f : 0.8f);
            // Меню лишається відкритим: наступне замовлення — ще один клік
            if (res.success() && event.getView().getTopInventory().getHolder() instanceof BoardHolder board) {
                String filter = "all".equals(board.npcRole()) ? null : board.npcRole();
                openSlotMap.put(player.getUniqueId(), fill(event.getView().getTopInventory(), player,
                        contractManager.availableForPhase(phaseManager, board.phaseId(), filter), board.phaseId()));
            }
        });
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
