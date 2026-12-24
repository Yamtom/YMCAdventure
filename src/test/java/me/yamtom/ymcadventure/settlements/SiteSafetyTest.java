package me.yamtom.ymcadventure.settlements;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.contracts.ContractDef;

class SiteSafetyTest {

    @Test
    void flagsPlayerBlocksButNotTerrain() {
        for (String s : List.of("oak_planks", "stone_bricks", "glass", "chest", "white_bed", "farmland",
                "cobblestone", "oak_door", "torch", "stripped_oak_log")) {
            assertTrue(SiteSafety.isManMade(s), s);
        }
        for (String s : List.of("grass_block", "stone", "dirt", "oak_log", "oak_leaves", "water", "sand",
                "short_grass", "snow", "deepslate", "mossy_cobblestone", "bee_nest", "moss_carpet")) {
            assertFalse(SiteSafety.isManMade(s), s);
        }
    }

    @Test
    void expeditionTargetStaysInsideBorder() {
        ContractDef.Site site = new ContractDef.Site(500, 90, 24, "a", "b");
        assertArrayEquals(new int[]{600, 0}, site.target(100, 0, 2000));
        assertArrayEquals(new int[]{968, 0}, site.target(580, 0, 2000));
    }

    @Test
    void groundFilterSkipsCanopyLogsAndFoliage() {
        for (String s : List.of("oak_leaves", "spruce_leaves", "dark_oak_log", "oak_wood", "birch_log",
                "warped_stem", "crimson_hyphae", "mangrove_roots", "brown_mushroom_block", "red_mushroom_block",
                "mushroom_stem", "bamboo", "snow", "short_grass", "tall_grass", "fern", "bee_nest",
                "moss_carpet", "vine", "oak_sapling", "sugar_cane", "cactus", "cobweb")) {
            assertTrue(SettlementLocator.isCanopyOrFoliage(s), s);
        }
        for (String s : List.of("grass_block", "dirt", "podzol", "coarse_dirt", "stone", "gravel",
                "sand", "water", "cobblestone", "deepslate", "moss_block", "mud")) {
            assertFalse(SettlementLocator.isCanopyOrFoliage(s), s);
        }
    }
}
