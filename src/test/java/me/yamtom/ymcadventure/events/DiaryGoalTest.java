package me.yamtom.ymcadventure.events;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import me.yamtom.ymcadventure.core.PersistenceManager.ConstructionRecord;
import org.junit.jupiter.api.Test;

class DiaryGoalTest {

    @Test
    void diaryIsCompleteOnlyOnceWhenEveryFragmentIsFound() {
        Map<String, Integer> progress = new HashMap<>();
        assertFalse(FirstSettlementModule.completesDiary(progress, "frag_1", 3));
        assertFalse(FirstSettlementModule.completesDiary(progress, "frag_1", 3));
        assertFalse(FirstSettlementModule.completesDiary(progress, "frag_3", 3));
        assertTrue(FirstSettlementModule.completesDiary(progress, "frag_2", 3));
        assertFalse(FirstSettlementModule.completesDiary(progress, "frag_2", 3));
    }

    @Test
    void settlingRequiresOneCompletedHouse() {
        assertFalse(FirstSettlementModule.hasCompletedHome(List.of()));
        assertFalse(FirstSettlementModule.hasCompletedHome(List.of(project("well_plaza", 3), project("house_north", 2))));
        assertTrue(FirstSettlementModule.hasCompletedHome(List.of(project("house_south", 3))));
    }

    @Test
    void expeditionsCannotBeInspectedFromUndergroundOrHighAboveTheMarker() {
        assertFalse(FirstSettlementModule.canInspectFromHeight(40, 70));
        assertFalse(FirstSettlementModule.canInspectFromHeight(80, 70));
        assertTrue(FirstSettlementModule.canInspectFromHeight(71, 70));
    }

    @Test
    void detectsWaterLavaAndIceForMarkerGrounding() {
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("water"));
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("lava"));
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("ice"));
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("packed_ice"));
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("blue_ice"));
        assertTrue(FirstSettlementModule.isLiquidOrIceKey("frosted_ice"));
        assertFalse(FirstSettlementModule.isLiquidOrIceKey("grass_block"));
        assertFalse(FirstSettlementModule.isLiquidOrIceKey("stone"));
        assertFalse(FirstSettlementModule.isLiquidOrIceKey("sand"));
    }

    private ConstructionRecord project(String id, int stage) {
        return new ConstructionRecord(id, "outpost", id, 0, 0, 0, 0, stage, stage, "IDLE", null, 0, 0, null);
    }
}
