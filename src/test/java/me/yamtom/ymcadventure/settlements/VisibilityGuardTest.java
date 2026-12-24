package me.yamtom.ymcadventure.settlements;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class VisibilityGuardTest {

    @Test
    void blocksWhenPlayerTooCloseOrChunkTracked() {
        VisibilityGuard guard = new VisibilityGuard(128.0, true);
        assertFalse(guard.canModify(List.of(90.0), false, 128), "Близько (<128) має блокуватися");
        assertFalse(guard.canModify(List.of(220.0), true, 128), "Відстежуваний чанк має блокуватися");
        assertFalse(guard.canModify(List.of(140.0), false, 128), "Дистанція < viewDistance(128)+32=160 має блокуватися");
        assertTrue(guard.canModify(List.of(200.0, 350.0), false, 128), "Далеко і не відстежується — дозволено");
        assertTrue(guard.canModify(List.of(), false, 128), "Немає гравців онлайн — дозволено");
    }

    @Test
    void forcesAfterADayUnlessSomeoneStandsOnTheSite() {
        long day = VisibilityGuard.MAX_WAIT_SECONDS;
        assertFalse(VisibilityGuard.canForce(List.of(90.0), day - 1));
        assertTrue(VisibilityGuard.canForce(List.of(90.0), day));
        assertFalse(VisibilityGuard.canForce(List.of(90.0, 20.0), day * 3));
    }

    @Test
    void allowsWithoutChunkTrackingWhenDisabled() {
        VisibilityGuard guard = new VisibilityGuard(128.0, false);
        assertFalse(guard.canModify(List.of(100.0), false, 160));
        assertTrue(guard.canModify(List.of(130.0), true, 160));
    }
}
