package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class EventSchedulerTest {

    private EventConfig loadConfig() {
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/event.yml")) {
            return EventConfig.fromYaml(in);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Instant kyiv(String localIso) {
        return LocalDateTime.parse(localIso).atZone(ZoneId.of("Europe/Kyiv")).toInstant();
    }

    @Test
    void scheduledBeforeStartActiveDuringAndEpilogueAfterEnd() {
        EventConfig cfg = loadConfig();
        ZoneId zone = ZoneId.of("Europe/Kyiv");

        EventScheduler before = new EventScheduler(cfg, Clock.fixed(kyiv("2026-12-24T23:59:59"), zone));
        assertEquals(EventLifecycleState.SCHEDULED, before.evaluateState("AUTO", false));
        assertEquals(1, before.timeUntilStart().getSeconds());

        EventScheduler atStart = new EventScheduler(cfg, Clock.fixed(kyiv("2026-12-25T00:00:00"), zone));
        assertEquals(EventLifecycleState.ACTIVE, atStart.evaluateState("AUTO", false));
        assertTrue(atStart.timeUntilStart().isZero());

        EventScheduler mid = new EventScheduler(cfg, Clock.fixed(kyiv("2027-01-15T12:30:00"), zone));
        assertEquals(EventLifecycleState.ACTIVE, mid.evaluateState("AUTO", false));

        EventScheduler beforeEnd = new EventScheduler(cfg, Clock.fixed(kyiv("2027-02-02T23:59:59"), zone));
        assertEquals(EventLifecycleState.ACTIVE, beforeEnd.evaluateState("AUTO", false));

        EventScheduler atEnd = new EventScheduler(cfg, Clock.fixed(kyiv("2027-02-03T00:00:00"), zone));
        assertEquals(EventLifecycleState.EPILOGUE, atEnd.evaluateState("AUTO", false));
        assertEquals(EventLifecycleState.PERSISTENT, atEnd.evaluateState("AUTO", true));
    }

    @Test
    void adminOverridesWorkSafely() {
        EventConfig cfg = loadConfig();
        ZoneId zone = ZoneId.of("Europe/Kyiv");
        EventScheduler early = new EventScheduler(cfg, Clock.fixed(kyiv("2026-12-22T05:00:00"), zone));
        assertEquals(EventLifecycleState.ACTIVE, early.evaluateState("FORCE_ACTIVE", false));
        assertEquals(EventLifecycleState.PAUSED, early.evaluateState("PAUSED", false));
    }
}
