package me.yamtom.ymcadventure.settlements;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.contracts.ContractDef;

class SiteSafetyTest {

    @Test
    void natureDoesNotCountAsAPlayerBlock() {
        assertTrue(SiteSafety.isNaturalChange("minecraft:farmland", "minecraft:dirt"));
        assertTrue(SiteSafety.isNaturalChange("minecraft:grass_block", "minecraft:dirt"));
        assertTrue(SiteSafety.isNaturalChange("minecraft:water", "minecraft:ice"));
        assertTrue(SiteSafety.isNaturalChange(null, "minecraft:dark_oak_leaves"));
        assertTrue(SiteSafety.isNaturalChange(null, "minecraft:cornflower"));
        assertFalse(SiteSafety.isNaturalChange(null, "minecraft:dirt"));
        assertFalse(SiteSafety.isNaturalChange(null, "minecraft:cobblestone"));
        assertFalse(SiteSafety.isNaturalChange("minecraft:grass_block", "minecraft:oak_planks"));
        assertFalse(SiteSafety.isNaturalChange("minecraft:stone", "minecraft:chest"));
        assertFalse(SiteSafety.isNaturalChange(null, "minecraft:ice"));
    }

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
    void starterLetterGivesOnlyTheNeighbourhood() {
        var dir = (java.util.function.BiFunction<Integer, Integer, String>)
                me.yamtom.ymcadventure.contracts.RewardManager::direction;
        assertEquals("захід", dir.apply(-560, 144));
        assertEquals("північ", dir.apply(0, -500));
        assertEquals("південний схід", dir.apply(300, 300));
        assertEquals("північний захід", dir.apply(-300, -300));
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

    @Test
    void foundationMaterialMatchesFloorAndStage() {
        assertEquals(Material.DIRT, ConstructionQueue.foundationMaterial("minecraft:coarse_dirt", 0, 0, 76, 0, 1));
        assertEquals(Material.DIRT, ConstructionQueue.foundationMaterial("minecraft:dirt_path", 1, 0, 75, 0, 2));
        assertEquals(Material.COBBLESTONE, ConstructionQueue.foundationMaterial("minecraft:coarse_dirt", 0, 0, 74, 0, 3));
        assertEquals(Material.COBBLESTONE, ConstructionQueue.foundationMaterial("minecraft:stone_bricks", 2, 1, 76, 2, 1));
        Material m0 = ConstructionQueue.foundationMaterial("minecraft:mossy_cobblestone", 0, 0, 0, 0, 1);
        Material m1 = ConstructionQueue.foundationMaterial("minecraft:mossy_cobblestone", 0, 1, 0, 0, 1);
        assertEquals(Material.MOSSY_COBBLESTONE, m0);
        assertEquals(Material.COBBLESTONE, m1);
    }

    @Test
    void medianHeightTracksSlopeWithinBounds() {
        assertEquals(76, SettlementLocator.medianHeight(new int[]{75, 75, 76, 77, 78}, 79));
        assertEquals(74, SettlementLocator.medianHeight(new int[]{60, 62, 65, 66, 68}, 79));
        assertEquals(84, SettlementLocator.medianHeight(new int[]{90, 91, 92}, 79));
        assertEquals(79, SettlementLocator.medianHeight(new int[]{}, 79));
    }
}
