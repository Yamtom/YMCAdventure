package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import me.yamtom.ymcadventure.core.PersistenceManager.ConstructionRecord;
import org.junit.jupiter.api.Test;

class EpilogueTransitionTest {

    private static ConstructionRecord rec(String id, int stage, String state) {
        return new ConstructionRecord(id, "first_outpost", id, 0, 64, 0, 0, stage, stage, state, null, 0, 0, null);
    }

    @Test
    void detectsFullRestorationAccurately() {
        assertFalse(EpilogueTransition.isFullyRestored(List.of(), 3));
        assertFalse(EpilogueTransition.isFullyRestored(List.of(rec("a", 3, "IDLE"), rec("b", 2, "IDLE")), 3));
        assertTrue(EpilogueTransition.isFullyRestored(List.of(rec("a", 3, "IDLE"), rec("b", 3, "IDLE")), 3));
    }

    @Test
    void respectsIntervalEnabledAndActiveBuildFlags() {
        long baseH = 500_000L;
        long baseSec = baseH * 3600L;

        assertFalse(EpilogueTransition.shouldTriggerBackgroundStep(false, 36, false, true, baseH, baseSec + 100 * 3600L));
        assertFalse(EpilogueTransition.shouldTriggerBackgroundStep(true, 36, true, true, baseH, baseSec + 100 * 3600L));
        assertFalse(EpilogueTransition.shouldTriggerBackgroundStep(true, 36, false, false, baseH, baseSec + 100 * 3600L));
        assertFalse(EpilogueTransition.shouldTriggerBackgroundStep(true, 36, false, true, baseH, baseSec + 35 * 3600L));
        assertTrue(EpilogueTransition.shouldTriggerBackgroundStep(true, 36, false, true, baseH, baseSec + 36 * 3600L));
    }

    @Test
    void prioritizesPartiallyBuiltProjectsBeforeEmptyPlots() {
        List<String> order = List.of("well_plaza", "warehouse", "house_north", "town_hall");
        List<ConstructionRecord> list = List.of(
                rec("well_plaza", 0, "IDLE"),
                rec("warehouse", 3, "IDLE"),
                rec("house_north", 1, "IDLE"),
                rec("town_hall", 2, "IDLE")
        );

        Optional<ConstructionRecord> next = EpilogueTransition.pickNextBackgroundProject(list, order, 3);
        assertTrue(next.isPresent());
        assertEquals("house_north", next.get().projectId(), "Почата споруда в плані раніше має йти першою");

        List<ConstructionRecord> onlyUnstarted = List.of(
                rec("town_hall", 0, "IDLE"),
                rec("well_plaza", 0, "IDLE")
        );
        assertEquals("well_plaza",
                EpilogueTransition.pickNextBackgroundProject(onlyUnstarted, order, 3).orElseThrow().projectId());
    }
}
