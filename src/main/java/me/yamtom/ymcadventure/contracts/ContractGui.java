package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

    private record BoardHolder(String npcRole) implements InventoryHolder {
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
        Inventory inv = Bukkit.createInventory(new BoardHolder(npcFilter == null ? "all" : npcFilter), 54,
                LEGACY.deserialize("§8" + titleUk));
        Map<Integer, String> slotToContract = new HashMap<>();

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

            Material icon = switch (c.category()) {
                case "SUPPLY" -> Material.BREAD;
                case "ADVENTURE" -> Material.IRON_SWORD;
                default -> Material.OAK_LOG;
            };
            List<String> lore = new ArrayList<>();
            lore.add("§7" + c.description());
            lore.add("");
            lore.add("§eВимоги:");
            if (c.site() != null) {
                lore.add("§f  • Дістатися місця: §e" + c.site().distance() + " блоків від поселення");
                lore.add("§7  Огляньте табличку або введіть /settlement survey");
                lore.add("§7  Повторний огляд: один аркуш паперу для звіту");
                lore.add("§8  (натисніть, щоб дізнатися координати)");
            }
            if (c.nightOnly()) {
                lore.add("§8  Зараховуються лише нічні сутички");
            }
            if (!c.mobs().isEmpty()) {
                lore.add("§8  Цілі: " + String.join(", ", c.mobs()));
            }
            for (ContractDef.Requirement r : c.requirements()) {
                if (r.isHunt()) {
                    lore.add("§f  • Ворожі моби: §e" + r.huntHostiles());
                } else {
                    lore.add("§f  • " + DeliveryManager.label(r) + " ×" + r.amount());
                }
            }
            if (!c.rewards().isEmpty()) {
                lore.add("§aВинагорода:");
                for (ContractDef.RewardItem rw : c.rewards()) {
                    lore.add("§a  • " + rw.material().replace("minecraft:", "") + " ×" + rw.amount());
                }
            }
            lore.add("");
            lore.add("§6» Натисніть, щоб здати!");

            inv.setItem(slot, RewardManager.namedItem(icon, "§6" + c.titleUk(), lore));
            slotToContract.put(slot, c.id());
            slot++;
        }

        player.openInventory(inv);
        openSlotMap.put(player.getUniqueId(), slotToContract);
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
            if (res.success()) {
                player.closeInventory();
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
