package me.yamtom.ymcadventure.contracts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BannerMeta;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.npcs.DialogueManager;

/**
 * Видача базових винагород за контракти та горизонтальних пам'ятних нагород:
 * <ul>
 *   <li><b>Founder's Chronicle</b> — книга з історією та іменами учасників</li>
 *   <li><b>Founder's Banner</b> — пам'ятний прапор поселення</li>
 *   <li><b>Pioneer's Compass</b> — компас, прив'язаний до магнетиту в центрі поселення</li>
 * </ul>
 */
public final class RewardManager {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private EventConfig config;
    private final PersistenceManager persistence;
    private final String settlementId;

    public RewardManager(EventConfig config, PersistenceManager persistence, String settlementId) {
        this.config = config;
        this.persistence = persistence;
        this.settlementId = settlementId;
    }

    public void reloadDependencies(EventConfig config) {
        this.config = config;
    }

    public void grantContractRewards(Player player, ContractDef contract) {
        for (ContractDef.RewardItem rw : contract.rewards()) {
            Material mat = Material.matchMaterial(rw.material());
            if (mat == null || rw.amount() <= 0) continue;
            giveOrDrop(player, new ItemStack(mat, rw.amount()));
        }
    }

    public boolean isEligibleForFounderRewards(UUID playerUuid) {
        return founderSnapshot().eligible().contains(playerUuid.toString());
    }

    public void freezeFounders(Instant epilogueAt) {
        freezeFoundersAt(epilogueAt.getEpochSecond());
    }

    private PersistenceManager.FounderSnapshot freezeFoundersAt(long epilogueUtc) {
        return persistence.freezeFounders(config.id(), Math.min(epilogueUtc, config.endInstant().getEpochSecond()),
                config.participationThreshold());
    }

    private PersistenceManager.FounderSnapshot founderSnapshot() {
        return persistence.loadEventState(config.id())
                .filter(PersistenceManager.EventStateRecord::epilogueFired)
                .map(state -> freezeFoundersAt(state.phaseStartedUtc()))
                .orElseGet(() -> new PersistenceManager.FounderSnapshot(Set.of(), Map.of()));
    }

    public List<String> claimFounderRewards(Player player, World world) {
        return claimFounderRewards(player, world, false);
    }

    public List<String> claimFounderRewards(Player player, World world, boolean fullyRestored) {
        UUID uuid = player.getUniqueId();
        List<String> granted = new ArrayList<>();
        if (!isEligibleForFounderRewards(uuid)) {
            return granted;
        }
        Set<String> claimed = JsonMini.readStringSet(persistence.getRewardsClaimedJson(uuid));

        if (claimed.add("founders_chronicle")) {
            giveOrDrop(player, createFoundersChronicle(fullyRestored));
            granted.add("Founder's Chronicle");
        }
        if (claimed.add("founders_banner")) {
            giveOrDrop(player, createFoundersBanner());
            granted.add("Founder's Banner");
        }
        if (claimed.add("pioneers_compass")) {
            giveOrDrop(player, createPioneersCompass(world));
            granted.add("Pioneer's Compass");
        }
        if (!granted.isEmpty()) {
            persistence.setRewardsClaimedJson(uuid, JsonMini.toJson(claimed));
        }
        return granted;
    }

    private static final String[] DIRECTIONS = {"північ", "північний схід", "схід", "південний схід",
            "південь", "південний захід", "захід", "північний захід"};

    /** Сторона світу для зсуву від спавну: північ — це {@code -Z}, схід — {@code +X}. */
    public static String direction(int dx, int dz) {
        double degrees = Math.toDegrees(Math.atan2(dx, -dz));
        return DIRECTIONS[Math.floorMod(Math.round((float) (degrees / 45.0)), 8)];
    }

    public ItemStack createStarterLetter(String direction, String title, String author, List<String> pages) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.title(Component.text(title));
        meta.author(Component.text(author));
        List<Component> compPages = new ArrayList<>();
        for (String p : pages) {
            compPages.add(Component.text(p.replace("{direction}", direction)));
        }
        meta.pages(compPages);
        book.setItemMeta(meta);
        return book;
    }

    public ItemStack createFoundersChronicle() {
        return createFoundersChronicle(false);
    }

    public ItemStack createFoundersChronicle(boolean fullyRestored) {
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(settlementId).orElse(null);
        String name = (set != null && set.name() != null && !set.name().isBlank()) ? set.name() : "Перше Поселення";
        Map<String, Integer> contributors = founderSnapshot().contributors();

        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.title(Component.text("Хроніка Засновників"));
        meta.author(Component.text("Староста громади"));

        String statusLine = fullyRestored
                ? "Стан: повністю відбудовано."
                : "Стан: відбудову продовжує громада.";
        List<Component> pages = new ArrayList<>();
        pages.add(Component.text("ХРОНІКА ЗАСНОВНИКІВ\n\nПоселення: " + name + "\n\nПеріод відновлення:\n25.12.2026 – 03.02.2027\n\n" + statusLine));

        StringBuilder sb = new StringBuilder("Учасники відновлення:\n\n");
        for (Map.Entry<String, Integer> e : contributors.entrySet()) {
            sb.append("• ").append(e.getKey()).append(" — ").append(e.getValue()).append(" різн. внесків\n");
        }
        pages.add(Component.text(sb.toString()));
        meta.pages(pages);
        book.setItemMeta(meta);
        return book;
    }

    public ItemStack createFoundersBanner() {
        ItemStack banner = new ItemStack(Material.WHITE_BANNER);
        BannerMeta meta = (BannerMeta) banner.getItemMeta();
        meta.displayName(LEGACY.deserialize("§6§lПрапор Засновників"));
        meta.lore(List.of(
                LEGACY.deserialize("§7Пам'ятний стяг події §eThe First Settlement"),
                LEGACY.deserialize("§825.12.2026 – 03.02.2027")
        ));
        meta.setPatterns(List.of(
                new Pattern(DyeColor.GREEN, PatternType.GRADIENT_UP),
                new Pattern(DyeColor.YELLOW, PatternType.RHOMBUS),
                new Pattern(DyeColor.BROWN, PatternType.BORDER),
                new Pattern(DyeColor.ORANGE, PatternType.TRIANGLE_BOTTOM)
        ));
        banner.setItemMeta(meta);
        return banner;
    }

    public ItemStack createPioneersCompass(World world) {
        ItemStack compass = new ItemStack(Material.COMPASS);
        CompassMeta meta = (CompassMeta) compass.getItemMeta();
        meta.displayName(LEGACY.deserialize("§6Компас Першопрохідця"));
        meta.lore(List.of(
                LEGACY.deserialize("§7Завжди вказує на центр першого поселення.")
        ));
        PersistenceManager.SettlementRecord set = persistence.loadSettlement(settlementId).orElse(null);
        if (world != null && set != null && set.centerX() != null && set.centerY() != null && set.centerZ() != null) {
            // Магнетит у шаблоні well_plaza стоїть на (origin + 4, origin + 1, origin + 6), а origin = (center - 4, center - 4)
            Location lode = new Location(world, set.centerX(), set.centerY() + 1, set.centerZ() + 2);
            meta.setLodestone(lode);
            meta.setLodestoneTracked(false);
        }
        compass.setItemMeta(meta);
        return compass;
    }

    private static final NamespacedKey INVOICE_KEY = NamespacedKey.fromString("ymcadventure:invoice");

    public ItemStack createInvoice() {
        ItemStack paper = namedItem(Material.PAPER, "§6Накладна зі старих припасів",
                List.of("§7Знайдена на руїнах складу.", "§7Віддайте її Інтенданту."));
        ItemMeta meta = paper.getItemMeta();
        meta.getPersistentDataContainer().set(INVOICE_KEY, PersistentDataType.BYTE, (byte) 1);
        paper.setItemMeta(meta);
        return paper;
    }

    public static boolean isInvoice(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(INVOICE_KEY, PersistentDataType.BYTE);
    }

    /** Нагорода за всі фрагменти щоденника: вони разом в одній книзі. */
    public ItemStack createPastChronicle(List<DialogueManager.FragmentDef> fragments) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.title(Component.text("Хроніка минулого"));
        meta.author(Component.text("Колишні мешканці"));
        List<Component> pages = new ArrayList<>();
        pages.add(Component.text("ХРОНІКА МИНУЛОГО\n\nТри записи знову разом. Тепер історію форпосту є кому пам'ятати."));
        for (DialogueManager.FragmentDef f : fragments) {
            pages.add(Component.text(f.title() + "\n\n" + f.text()));
        }
        meta.pages(pages);
        book.setItemMeta(meta);
        return book;
    }

    public ItemStack createLoreBook(String title, String author, String text) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.title(Component.text(title));
        meta.author(Component.text(author));
        meta.pages(List.of(Component.text(text)));
        book.setItemMeta(meta);
        return book;
    }

    public void giveOrDrop(Player player, ItemStack item) {
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(item);
        for (ItemStack left : overflow.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), left);
        }
    }

    public static ItemStack namedItem(Material mat, String title, List<String> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(LEGACY.deserialize(title));
        if (lore != null && !lore.isEmpty()) {
            meta.lore(lore.stream().map(LEGACY::deserialize).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }
}
