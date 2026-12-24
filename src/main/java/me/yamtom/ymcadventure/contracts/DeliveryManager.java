package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.core.ResourceEconomy;

/**
 * Атомарне виконання контрактів та облік здачі ресурсів (із блокуванням Creative/Spectator
 * за патерном {@code FrontierContracts}, замороженими квитанціями та записом у {@code ledger_history}).
 */
public final class DeliveryManager {

    private final String eventId;
    private final String settlementId;
    private final PersistenceManager persistence;
    private static final NamespacedKey RECEIPT = new NamespacedKey("ymcadventure", "delivery_receipt");

    public DeliveryManager(String eventId, String settlementId,
                           PersistenceManager persistence) {
        this.eventId = eventId;
        this.settlementId = settlementId;
        this.persistence = persistence;
    }

    /** Предмети з {@code contracts.yml}, яких немає серед ванільних матеріалів. */
    public static final String INVOICE = "ymc:invoice";
    public static final String COOKED_FOOD = "ymc:cooked_food";
    public static final Set<String> CUSTOM_ITEMS = Set.of(INVOICE, COOKED_FOOD);

    private static final Set<Material> COOKED = Set.of(
            Material.COOKED_BEEF, Material.COOKED_PORKCHOP, Material.COOKED_CHICKEN, Material.COOKED_MUTTON,
            Material.COOKED_RABBIT, Material.COOKED_COD, Material.COOKED_SALMON);

    public record DeliveryResult(boolean success, String messageUk) {}

    record DeliveryLine(String item, int amount) {}
    record DeliveryPlan(String contractId, String category, String playerName, long time,
                        List<DeliveryLine> lines, Map<String, Integer> stock, Map<String, Integer> progress,
                        List<ContractDef.RewardItem> rewards, int resetGoal) {}
    enum Recovery { CANCEL, COMMIT, PAY, FINISH, INCONSISTENT }

    public DeliveryResult tryComplete(Player player, ContractDef contract, Instant now) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return new DeliveryResult(false, "§cУ цьому режимі здавати контракти заборонено.");
        }
        try {
            if (!recoverDelivery(player)) {
                return new DeliveryResult(false, "§eЗвільніть місце для попередньої винагороди й клацніть знову.");
            }
            return startDelivery(player, contract, now);
        } catch (RuntimeException error) {
            org.bukkit.Bukkit.getLogger().log(java.util.logging.Level.WARNING, "YMCAdventure: delivery recovery needed", error);
            return new DeliveryResult(false, "§cЗапис поставки не завершено. Статус перевіриться при повторній спробі або вході.");
        }
    }

    private DeliveryResult startDelivery(Player player, ContractDef contract, Instant now) {
        UUID uuid = player.getUniqueId();
        long time = now.getEpochSecond();
        long wait = secondsUntilReady(uuid, contract, time);
        if (wait == Long.MAX_VALUE) return new DeliveryResult(false, "§7Ти вже виконав це завдання.");
        if (wait > 0) return new DeliveryResult(false, "§eПерерва ще ~" + duration(wait) + ".");

        PlayerInventory inventory = player.getInventory();
        ItemStack[] before = copyContents(inventory.getStorageContents());
        ItemStack[] charged = copyContents(before);
        List<DeliveryLine> lines = new ArrayList<>();
        int resetGoal = 0;
        if ("EXPEDITION".equals(contract.type())) {
            if (!persistence.loadQuestProgress(uuid, contract.id())
                    .map(PersistenceManager.QuestProgressRecord::completed).orElse(false)) {
                return new DeliveryResult(false, expeditionHint(player, contract.site()));
            }
            resetGoal = 1;
        } else if ("HUNT".equals(contract.type())) {
            resetGoal = contract.huntGoal();
            int current = persistence.loadQuestProgress(uuid, contract.id())
                    .map(PersistenceManager.QuestProgressRecord::progress).orElse(0);
            if (current < resetGoal) {
                return new DeliveryResult(false, "§eПрогрес полювання: §f" + current + " / " + resetGoal);
            }
        } else {
            for (ContractDef.Requirement req : contract.requirements()) {
                int taken = removeMatching(charged, req);
                if (taken < req.amount()) {
                    String hint = !INVOICE.equals(req.material()) && countByMaterial(inventory, req) > taken
                            ? " §8(зачаровані, пошкоджені й квестові речі не приймаються)" : "";
                    return new DeliveryResult(false, "§cБракує предметів: §f" + label(req)
                            + " §7(" + taken + " / " + req.amount() + ")" + hint);
                }
                lines.add(new DeliveryLine(req.isTag() ? req.materialTag() : req.material(), req.amount()));
            }
        }

        var plan = new DeliveryPlan(contract.id(), contract.category(), player.getName(), time,
                lines, contract.storageEffects(), contract.progressEffects(), contract.rewards(), resetGoal);
        var delivery = new PersistenceManager.PendingDelivery(eventId, uuid, UUID.randomUUID().toString(),
                JsonMini.toJson(plan), false);
        persistence.prepareDelivery(delivery);
        try {
            inventory.setStorageContents(charged);
            writeReceipt(player, delivery.id());
            player.saveData();
            commitDelivery(delivery, plan);
        } catch (RuntimeException error) {
            try {
                var current = persistence.pendingDelivery(eventId, uuid).orElseThrow();
                if (current.id().equals(delivery.id()) && !current.committed()) {
                    inventory.setStorageContents(before);
                    writeReceipt(player, null);
                    player.saveData();
                    persistence.clearDelivery(delivery);
                    return new DeliveryResult(false, "§cЗапис поставки не вдався. Предмети та прогрес збережено.");
                }
            } catch (RuntimeException recoveryError) {
                error.addSuppressed(recoveryError);
            }
            throw error;
        }
        boolean paid = recoverDelivery(player);
        return new DeliveryResult(true, paid ? "§a✦ Контракт «" + contract.titleUk() + "» виконано!"
                : "§a✦ Контракт виконано. Винагорода чекає на вільне місце в інвентарі.");
    }

    void commitDelivery(PersistenceManager.PendingDelivery delivery, DeliveryPlan plan) {
        UUID uuid = delivery.player();
        persistence.commitDelivery(delivery, () -> {
            if (plan.resetGoal() > 0) {
                persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                        uuid, plan.contractId(), 0, plan.resetGoal(), false, "[]", plan.time()));
            }
            for (DeliveryLine line : plan.lines()) {
                persistence.appendLedger(plan.time(), eventId, settlementId, "contracts", uuid,
                        line.item(), plan.category().toLowerCase(java.util.Locale.ROOT), line.amount(), plan.contractId());
            }
            persistence.recordPlayerSeen(uuid, plan.playerName(), plan.time());
            persistence.recordContractCompletion(eventId, plan.contractId(), uuid, 1, plan.time());
            applySettlementEffect(plan.stock(), plan.progress());
        });
    }

    static Recovery recoveryAction(PersistenceManager.PendingDelivery delivery, String receipt) {
        if (delivery.committed() && (delivery.id() + ":paid").equals(receipt)) return Recovery.FINISH;
        if (delivery.id().equals(receipt)) return delivery.committed() ? Recovery.PAY : Recovery.COMMIT;
        return delivery.committed() ? Recovery.INCONSISTENT : Recovery.CANCEL;
    }

    public boolean recoverDelivery(Player player) {
        var delivery = persistence.pendingDelivery(eventId, player.getUniqueId()).orElse(null);
        if (delivery == null) return true;
        String receipt = player.getPersistentDataContainer().get(RECEIPT, PersistentDataType.STRING);
        Recovery action = recoveryAction(delivery, receipt);
        switch (action) {
            case CANCEL -> persistence.clearDelivery(delivery);
            case FINISH -> {
                player.saveData();
                persistence.clearDelivery(delivery);
            }
            case INCONSISTENT -> throw new IllegalStateException("Missing player receipt for committed delivery " + delivery.id());
            case COMMIT, PAY -> {
                DeliveryPlan plan = JsonMini.read(delivery.payload(), DeliveryPlan.class);
                if (action == Recovery.COMMIT) {
                    player.saveData();
                    commitDelivery(delivery, plan);
                }
                PlayerInventory inventory = player.getInventory();
                ItemStack[] paid = copyContents(inventory.getStorageContents());
                for (var reward : plan.rewards()) {
                    Material material = Material.matchMaterial(reward.material());
                    if (material != null && reward.amount() > 0
                            && !addReward(paid, new ItemStack(material), reward.amount(), inventory.getMaxStackSize())) return false;
                }
                inventory.setStorageContents(paid);
                writeReceipt(player, delivery.id() + ":paid");
                player.saveData();
                persistence.clearDelivery(delivery);
            }
        }
        return true;
    }

    private static void writeReceipt(Player player, String receipt) {
        var data = player.getPersistentDataContainer();
        if (receipt == null) data.remove(RECEIPT);
        else data.set(RECEIPT, PersistentDataType.STRING, receipt);
    }

    private static ItemStack[] copyContents(ItemStack[] contents) {
        ItemStack[] copy = contents.clone();
        for (int i = 0; i < copy.length; i++) if (copy[i] != null) copy[i] = copy[i].clone();
        return copy;
    }

    private static boolean addReward(ItemStack[] slots, ItemStack item, int remaining, int inventoryLimit) {
        int limit = Math.min(item.getMaxStackSize(), inventoryLimit);
        for (ItemStack slot : slots) {
            if (remaining == 0) return true;
            if (slot == null || !slot.isSimilar(item)) continue;
            int add = Math.min(Math.max(0, limit - slot.getAmount()), remaining);
            slot.setAmount(slot.getAmount() + add);
            remaining -= add;
        }
        for (int i = 0; i < slots.length && remaining > 0; i++) {
            if (slots[i] != null && !slots[i].getType().isAir()) continue;
            int add = Math.min(limit, remaining);
            slots[i] = item.asQuantity(add);
            remaining -= add;
        }
        return remaining == 0;
    }

    /** 0 = можна здавати; {@code Long.MAX_VALUE} = разове й уже виконане. */
    long secondsUntilReady(UUID uuid, ContractDef contract, long nowUtc) {
        if (contract.cooldownHours() <= 0 && contract.repeatable()) return 0;
        Long last = persistence.getLastCompletionTime(uuid, contract.id());
        if (last == null) return 0;
        if (contract.cooldownHours() <= 0) return Long.MAX_VALUE;
        return Math.max(0, last + contract.cooldownHours() * 3600L - nowUtc);
    }

    static String duration(long seconds) {
        long mins = Math.max(1, (seconds + 59) / 60);
        return mins < 60 ? mins + " хв" : (mins + 59) / 60 + " год";
    }

    /** {@code null}, поки центр поселення невідомий. */
    int[] expeditionTarget(Player player, ContractDef.Site site) {
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(settlementId).orElse(null);
        if (set == null || set.centerX() == null || set.centerZ() == null) return null;
        return site.target(set.centerX(), set.centerZ(), player.getWorld().getWorldBorder().getSize());
    }

    boolean expeditionReached(UUID uuid, ContractDef contract) {
        return persistence.loadQuestProgress(uuid, contract.id())
                .map(PersistenceManager.QuestProgressRecord::completed).orElse(false);
    }

    int huntProgress(UUID uuid, ContractDef contract) {
        return persistence.loadQuestProgress(uuid, contract.id())
                .map(PersistenceManager.QuestProgressRecord::progress).orElse(0);
    }

    private String expeditionHint(Player player, ContractDef.Site site) {
        int[] t = expeditionTarget(player, site);
        if (t == null) return "§eДорога туди ще невідома.";
        return "§eВирушайте до точки §fX: " + t[0] + ", Z: " + t[1] + "§e. На місці клацніть табличку; повторно — з папером.";
    }

    /** @return {@code true}, якщо точку досягнуто вперше в цьому циклі контракту */
    public boolean recordExpedition(UUID playerUuid, ContractDef contract, Instant now) {
        long nowUtc = now.getEpochSecond();
        boolean already = persistence.loadQuestProgress(playerUuid, contract.id())
                .map(PersistenceManager.QuestProgressRecord::completed).orElse(false);
        Long last = persistence.getLastCompletionTime(playerUuid, contract.id());
        if (already || (last != null && nowUtc < last + contract.cooldownHours() * 3600L)) return false;
        persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                playerUuid, contract.id(), 1, 1, true, "[]", nowUtc));
        return true;
    }

    public int recordHostileKill(UUID playerUuid, String contractId, int goal, Instant now) {
        long nowUtc = now.getEpochSecond();
        Optional<PersistenceManager.QuestProgressRecord> curOpt = persistence.loadQuestProgress(playerUuid, contractId);
        int next = Math.min(goal, curOpt.map(PersistenceManager.QuestProgressRecord::progress).orElse(0) + 1);
        persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                playerUuid, contractId, next, goal, next >= goal, "[]", nowUtc
        ));
        return next;
    }

    public record DiaryResult(boolean personalAdded, boolean personalComplete, boolean sharedAdded, boolean sharedComplete) {}

    public DiaryResult recordFragment(UUID playerUuid, String fragmentId, int totalGoal, Instant now, ContractDef diaryQuest) {
        return persistence.transaction(() -> {
            long time = now.getEpochSecond();
            var settlement = persistence.loadSettlement(settlementId).orElseThrow();
            var progress = JsonMini.readIntMap(settlement.phaseProgressJson());
            var found = persistence.loadQuestProgress(playerUuid, "a_forgotten_history")
                    .map(r -> JsonMini.readStringSet(r.fragmentsJson())).orElseGet(java.util.LinkedHashSet::new);
            boolean personalAdded = found.add(fragmentId);
            boolean personalComplete = personalAdded && found.size() == totalGoal;
            if (personalAdded) {
                persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(playerUuid,
                        "a_forgotten_history", found.size(), totalGoal, personalComplete, JsonMini.toJson(found), time));
                persistence.recordStoryContribution(eventId, "story:diary", playerUuid, time);
            }

            boolean sharedAdded = progress.putIfAbsent("diary:" + fragmentId, 1) == null;
            boolean sharedComplete = sharedAdded
                    && progress.keySet().stream().filter(key -> key.startsWith("diary:")).count() == totalGoal;
            if (sharedComplete) progress.merge("remnants_of_the_past", 5, Integer::sum);
            if (sharedAdded) {
                persistence.saveSettlement(new PersistenceManager.SettlementRecord(settlement.settlementId(),
                        settlement.name(), settlement.world(), settlement.centerX(), settlement.centerY(), settlement.centerZ(),
                        settlement.discovered(), settlement.discoveredUtc(), settlement.discoveredByUuid(),
                        settlement.storageJson(), JsonMini.toJson(progress), settlement.unlockedNpcsJson(), settlement.placedInitial()));
            }
            if (personalComplete && diaryQuest != null) applySettlementEffect(diaryQuest);
            return new DiaryResult(personalAdded, personalComplete, sharedAdded, sharedComplete);
        });
    }

    public void applySettlementEffect(ContractDef contract) {
        applySettlementEffect(contract.storageEffects(), contract.progressEffects());
    }

    private void applySettlementEffect(Map<String, Integer> stockEffects, Map<String, Integer> progressEffects) {
        PersistenceManager.SettlementRecord cur = persistence.loadSettlement(settlementId).orElse(
                new PersistenceManager.SettlementRecord(settlementId, null, "adventure",
                        null, null, null, false, null, null, "{}", "{}", "[]", false)
        );
        Map<String, Integer> storage = new LinkedHashMap<>(JsonMini.readIntMap(cur.storageJson()));
        Map<String, Integer> progress = new LinkedHashMap<>(JsonMini.readIntMap(cur.phaseProgressJson()));

        stockEffects.forEach((k, v) -> storage.merge(k, v, Integer::sum));
        progressEffects.forEach((k, v) -> progress.merge(k, v, Integer::sum));
        // Накопичувальний облік доставок: склад витрачається на будівництво, а квота — ні
        stockEffects.forEach((k, v) ->
                progress.merge(ResourceEconomy.DELIVERED_PREFIX + k, v, Integer::sum));

        persistence.saveSettlement(new PersistenceManager.SettlementRecord(
                cur.settlementId(), cur.name(), cur.world(),
                cur.centerX(), cur.centerY(), cur.centerZ(),
                cur.discovered(), cur.discoveredUtc(), cur.discoveredByUuid(),
                JsonMini.toJson(storage), JsonMini.toJson(progress), cur.unlockedNpcsJson(), cur.placedInitial()
        ));
    }

    public static boolean matchesRequirement(Material mat, ContractDef.Requirement req) {
        if (mat == null || mat == Material.AIR) return false;
        if (req.isTag()) {
            return switch (req.materialTag()) {
                case "minecraft:logs" -> Tag.LOGS.isTagged(mat);
                case "minecraft:wool" -> Tag.WOOL.isTagged(mat);
                case "minecraft:planks" -> Tag.PLANKS.isTagged(mat);
                default -> false;
            };
        }
        if (req.material() == null) return false;
        if (COOKED_FOOD.equals(req.material())) return COOKED.contains(mat);
        Material target = Material.matchMaterial(req.material());
        return target != null && mat == target;
    }

    static Component name(ContractDef.Requirement req) {
        String id = req.isTag() ? req.materialTag() : req.material();
        if (CUSTOM_ITEMS.contains(id)) return Component.text(label(req), NamedTextColor.WHITE);
        return switch (id) {
            case "minecraft:logs" -> Component.text("колоди", NamedTextColor.WHITE);
            case "minecraft:wool" -> Component.text("вовна", NamedTextColor.WHITE);
            case "minecraft:planks" -> Component.text("дошки", NamedTextColor.WHITE);
            default -> name(id, NamedTextColor.WHITE);
        };
    }

    static Component name(String materialId, NamedTextColor color) {
        Material material = Material.matchMaterial(materialId);
        return material == null ? Component.text(materialId, color)
                : Component.translatable(material.translationKey(), color);
    }

    public static String label(ContractDef.Requirement req) {
        String id = req.isTag() ? req.materialTag() : req.material();
        if (INVOICE.equals(id)) return "накладна зі складу";
        if (COOKED_FOOD.equals(id)) return "смажене м'ясо чи риба";
        if ("minecraft:logs".equals(id)) return "колоди";
        if ("minecraft:wool".equals(id)) return "вовна";
        if ("minecraft:planks".equals(id)) return "дошки";
        return id.replace("minecraft:", "");
    }

    /** Чиста перевірка метаданих предмета (без Paper Runtime, для unit-тестів). */
    public static boolean isPlainMeta(boolean hasEnchants, boolean hasDisplayName, boolean hasLore,
                                      boolean hasPdcKeys, boolean hasDamage) {
        return !hasEnchants && !hasDisplayName && !hasLore && !hasPdcKeys && !hasDamage;
    }

    /** Дозволяє здавати лише звичайні, непошкоджені, незачаровані та неквестові предмети. */
    public static boolean isPlainItem(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        if (!item.hasItemMeta()) return true;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return true;
        boolean damaged = meta instanceof Damageable d && d.hasDamage();
        return isPlainMeta(
                meta.hasEnchants(),
                meta.hasDisplayName(),
                meta.hasLore(),
                !meta.getPersistentDataContainer().getKeys().isEmpty(),
                damaged
        );
    }

    private static boolean matchesItem(ItemStack item, ContractDef.Requirement req) {
        if (INVOICE.equals(req.material())) return RewardManager.isInvoice(item);
        return isPlainItem(item) && matchesRequirement(item.getType(), req);
    }

    int countMatching(PlayerInventory inv, ContractDef.Requirement req) {
        int total = 0;
        for (ItemStack item : inv.getStorageContents()) {
            if (item != null && matchesItem(item, req)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private int countByMaterial(PlayerInventory inv, ContractDef.Requirement req) {
        int total = 0;
        for (ItemStack item : inv.getStorageContents()) {
            if (item != null && matchesRequirement(item.getType(), req)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private int removeMatching(ItemStack[] contents, ContractDef.Requirement req) {
        int remaining = req.amount();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (item == null || !matchesItem(item, req)) continue;
            int take = Math.min(remaining, item.getAmount());
            if (take >= item.getAmount()) {
                contents[i] = null;
            } else {
                item.setAmount(item.getAmount() - take);
            }
            remaining -= take;
        }
        return req.amount() - remaining;
    }

    public static NamespacedKey keyOf(String s) {
        return NamespacedKey.fromString(s);
    }
}
