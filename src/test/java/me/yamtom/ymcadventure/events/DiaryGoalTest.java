package me.yamtom.ymcadventure.events;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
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
}
