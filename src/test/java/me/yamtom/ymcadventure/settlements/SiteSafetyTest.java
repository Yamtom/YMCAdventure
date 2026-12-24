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
    void canopyIsNotGround() {
        for (String s : List.of("oak_leaves", "spruce_log", "oak_wood", "brown_mushroom_block",
                "mushroom_stem", "bamboo", "bee_nest", "snow")) {
            assertTrue(SiteSafety.isCanopy(s), s);
        }
        for (String s : List.of("grass_block", "stone", "dirt_path", "snow_block", "moss_block",
                "oak_planks", "stripped_oak_log", "stripped_oak_wood", "water")) {
            assertFalse(SiteSafety.isCanopy(s), s);
        }
    }

    @Test
    void starterLetterGivesOnlyTheNeighbourhood() {
        assertEquals(-600, me.yamtom.ymcadventure.contracts.RewardManager.approximate(-560));
        assertEquals(100, me.yamtom.ymcadventure.contracts.RewardManager.approximate(144));
    }

    @Test
    void expeditionTargetStaysInsideBorder() {
        ContractDef.Site site = new ContractDef.Site(500, 90, 24, "a", "b");
        assertArrayEquals(new int[]{600, 0}, site.target(100, 0, 2000));
        assertArrayEquals(new int[]{968, 0}, site.target(580, 0, 2000));
    }
}
