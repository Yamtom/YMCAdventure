package me.yamtom.ymcadventure.settlements;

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

    /** Дерева та інший «дах» над ґрунтом: при визначенні висоти землі їх пропускаємо. */
    private static final Pattern CANOPY = Pattern.compile(
            "_(leaves|mushroom_block)$"
                    + "|^(?!stripped_).+_(log|wood)$"
                    + "|^(mushroom_stem|bamboo|bee_nest|cocoa|vine|snow)$");

    private SiteSafety() {}

    /** @param materialKey ключ матеріалу без простору назв, наприклад {@code oak_leaves} */
    public static boolean isCanopy(String materialKey) {
        return CANOPY.matcher(materialKey).find();
    }

    /** @param materialKey ключ матеріалу без простору назв, наприклад {@code oak_planks} */
    public static boolean isManMade(String materialKey) {
        if (materialKey.endsWith("moss_carpet")) return false; // природна рослинність
        return MAN_MADE.matcher(materialKey).find();
    }
}
