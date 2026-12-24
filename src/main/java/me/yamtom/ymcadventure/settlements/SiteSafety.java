package me.yamtom.ymcadventure.settlements;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Евристика «цей блок поставив гравець (або це чужа споруда)» для вибору місця під форпост.
 * Природні колоди, камінь, ґрунт і рослинність сюди не входять.
 */
public final class SiteSafety {

    private static final Pattern MAN_MADE = Pattern.compile(
            "_(planks|stairs|slab|door|trapdoor|fence|fence_gate|wall|bed|wool|carpet|concrete|concrete_powder|"
                    + "glazed_terracotta|sign|banner|button|pressure_plate|glass|glass_pane|shulker_box|rail|bricks)$"
                    + "|^(stripped_|waxed_|polished_|chiseled_|cut_|smooth_stone|smooth_quartz)"
                    + "|^(glass|glass_pane|bricks|cobblestone|farmland|dirt_path|torch|wall_torch|lantern|soul_lantern|"
                    + "crafting_table|furnace|chest|trapped_chest|barrel|ladder|rail|scaffolding|hay_block|bookshelf|"
                    + "iron_block|gold_block|diamond_block|emerald_block|redstone_wire|cake|anvil|cauldron|composter)$");

    private static final Set<String> SOIL = Set.of(
            "dirt", "grass_block", "farmland", "dirt_path", "coarse_dirt", "podzol",
            "rooted_dirt", "mycelium", "mud", "moss_block");

    private static final Pattern GROWTH = Pattern.compile(
            ".*_leaves|.*_tulip|short_grass|tall_grass|fern|large_fern|bush|dead_bush|leaf_litter|vine|moss_carpet"
                    + "|snow|brown_mushroom|red_mushroom|sugar_cane|pink_petals|wildflowers|glow_lichen|hanging_roots"
                    + "|dandelion|poppy|blue_orchid|allium|azure_bluet|oxeye_daisy|cornflower|lily_of_the_valley"
                    + "|sunflower|lilac|rose_bush|peony");

    /**
     * Чи могла ділянка змінитися так сама: ґрунт став іншим ґрунтом (зокрема витоптана грядка),
     * вода замерзла чи відтанула, щось виросло або випав сніг.
     *
     * @param expected матеріал на знімку ({@code null}, якщо там було повітря)
     * @param actual   матеріал зараз
     */
    public static boolean isNaturalChange(String expected, String actual) {
        String now = bare(actual);
        if (GROWTH.matcher(now).matches()) return true;
        if (expected == null) return false;
        String was = bare(expected);
        if (SOIL.contains(was) && SOIL.contains(now)) return true;
        return (was.equals("water") && now.endsWith("ice")) || (was.endsWith("ice") && now.equals("water"));
    }

    private static String bare(String key) {
        return key.startsWith("minecraft:") ? key.substring("minecraft:".length()) : key;
    }

    private SiteSafety() {}

    /** @param materialKey ключ матеріалу без простору назв, наприклад {@code oak_planks} */
    public static boolean isManMade(String materialKey) {
        if (materialKey.endsWith("moss_carpet")) return false; // природна рослинність
        return MAN_MADE.matcher(materialKey).find();
    }
}
