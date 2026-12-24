package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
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
    private final RewardManager rewardManager;

    public DeliveryManager(String eventId, String settlementId,
                           PersistenceManager persistence, RewardManager rewardManager) {
        this.eventId = eventId;
        this.settlementId = settlementId;
        this.persistence = persistence;
        this.rewardManager = rewardManager;
    }

    /** Предмети з {@code contracts.yml}, яких немає серед ванільних матеріалів. */
    public static final String INVOICE = "ymc:invoice";
    public static final String COOKED_FOOD = "ymc:cooked_food";
    public static final Set<String> CUSTOM_ITEMS = Set.of(INVOICE, COOKED_FOOD);

    private static final Set<Material> COOKED = Set.of(
            Material.COOKED_BEEF, Material.COOKED_PORKCHOP, Material.COOKED_CHICKEN, Material.COOKED_MUTTON,
            Material.COOKED_RABBIT, Material.COOKED_COD, Material.COOKED_SALMON);

    public record DeliveryResult(boolean success, String messageUk) {}

    public DeliveryResult tryComplete(Player player, ContractDef contract, Instant now) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return new DeliveryResult(false, "§cУ режимі творчості або спостерігача здавати контракти заборонено.");
        }
        UUID uuid = player.getUniqueId();
        long nowUtc = now.getEpochSecond();

        // Перевірка cooldown
        long wait = secondsUntilReady(uuid, contract, nowUtc);
        if (wait == Long.MAX_VALUE) {
            return new DeliveryResult(false, "§7Ти вже виконав це завдання.");
        }
        if (wait > 0) {
            return new DeliveryResult(false, "§eПерерва ще ~" + duration(wait) + ".");
        }

        // Експедиція: спершу треба дістатися цілі
        if ("EXPEDITION".equals(contract.type())) {
            boolean reached = persistence.loadQuestProgress(uuid, contract.id())
                    .map(PersistenceManager.QuestProgressRecord::completed).orElse(false);
            if (!reached) {
                return new DeliveryResult(false, expeditionHint(player, contract.site()));
            }
            persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                    uuid, contract.id(), 0, 1, false, "[]", nowUtc));
        } else if ("HUNT".equals(contract.type())) {
            int huntGoal = contract.requirements().stream().mapToInt(ContractDef.Requirement::huntHostiles).sum();
            Optional<PersistenceManager.QuestProgressRecord> qp = persistence.loadQuestProgress(uuid, contract.id());
            int cur = qp.map(PersistenceManager.QuestProgressRecord::progress).orElse(0);
            if (cur < huntGoal) {
                return new DeliveryResult(false, "§eПрогрес полювання: §f" + cur + " / " + huntGoal + "§e ворожих мобів біля поселення.");
            }
            // Скидаємо лічильник для повторного циклу
            persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                    uuid, contract.id(), 0, huntGoal, true, "[]", nowUtc
            ));
        } else {
            // Перевіряємо наявність усіх потрібних предметів (атомарно перед вилученням)
            PlayerInventory inv = player.getInventory();
            for (ContractDef.Requirement req : contract.requirements()) {
                int have = countMatching(inv, req);
                if (have < req.amount()) {
                    String hint = (!INVOICE.equals(req.material()) && countByMaterial(inv, req) > have)
                            ? " §8(зачаровані, пошкоджені й квестові речі не приймаються)"
                            : "";
                    return new DeliveryResult(false,
                            "§cБракує предметів: §f" + label(req)
                                    + " §7(" + have + " / " + req.amount() + ")" + hint);
                }
            }
            // Вилучаємо предмети
            for (ContractDef.Requirement req : contract.requirements()) {
                removeMatching(inv, req, req.amount());
                persistence.appendLedger(
                        nowUtc, eventId, settlementId, "contracts", uuid,
                        req.isTag() ? req.materialTag() : req.material(),
                        contract.category().toLowerCase(), req.amount(), contract.id()
                );
            }
        }

        // Записуємо виконання та оновлюємо приховані запаси/прогрес поселення
        persistence.recordPlayerSeen(uuid, player.getName(), nowUtc);
        persistence.recordContractCompletion(eventId, contract.id(), uuid, 1, nowUtc);
        applySettlementEffect(contract);

        // Видаємо горизонтальні / базові винагороди
        rewardManager.grantContractRewards(player, contract);
        return new DeliveryResult(true, "§a✦ Контракт «" + contract.titleUk() + "» виконано! Дякуємо за допомогу поселенню.");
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

    public boolean recordFragment(UUID playerUuid, String fragmentId, int totalGoal, Instant now) {
        long nowUtc = now.getEpochSecond();
        Optional<PersistenceManager.QuestProgressRecord> curOpt = persistence.loadQuestProgress(playerUuid, "a_forgotten_history");
        Set<String> found = curOpt.map(r -> JsonMini.readStringSet(r.fragmentsJson()))
                .orElseGet(java.util.LinkedHashSet::new);
        boolean added = found.add(fragmentId);
        if (!added) return false;
        boolean done = found.size() >= totalGoal;
        persistence.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                playerUuid, "a_forgotten_history", found.size(), totalGoal, done, JsonMini.toJson(found), nowUtc
        ));
        return true;
    }

    public void applySettlementEffect(ContractDef contract) {
        PersistenceManager.SettlementRecord cur = persistence.loadSettlement(settlementId).orElse(
                new PersistenceManager.SettlementRecord(settlementId, null, "adventure",
                        null, null, null, false, null, null, "{}", "{}", "[]", false)
        );
        Map<String, Integer> storage = new LinkedHashMap<>(JsonMini.readIntMap(cur.storageJson()));
        Map<String, Integer> progress = new LinkedHashMap<>(JsonMini.readIntMap(cur.phaseProgressJson()));

        contract.storageEffects().forEach((k, v) -> storage.merge(k, v, Integer::sum));
        contract.progressEffects().forEach((k, v) -> progress.merge(k, v, Integer::sum));
        // Накопичувальний облік доставок: склад витрачається на будівництво, а квота — ні
        contract.storageEffects().forEach((k, v) ->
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

    private void removeMatching(PlayerInventory inv, ContractDef.Requirement req, int amount) {
        int remaining = amount;
        ItemStack[] contents = inv.getStorageContents();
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
        inv.setStorageContents(contents);
    }

    public static NamespacedKey keyOf(String s) {
        return NamespacedKey.fromString(s);
    }
}
