package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PhaseManagerTest {

    private PhaseManager loadManager() {
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/phases.yml")) {
            return PhaseManager.fromYaml(in, ZoneId.of("Europe/Kyiv"), true);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Instant kyiv(String localIso) {
        return LocalDateTime.parse(localIso).atZone(ZoneId.of("Europe/Kyiv")).toInstant();
    }

    @Test
    void hybridGateRequiresBothCalendarAndProgress() {
        PhaseManager pm = loadManager();
        // Early completion on Dec 27 still waits for Dec 30 calendar window
        assertTrue(pm.evaluateTransition("remnants_of_the_past", kyiv("2026-12-27T12:00:00"), true,
                Map.of("remnants_of_the_past", 15)).isEmpty());

        // Dec 30 without discovery stays on phase 1
        assertTrue(pm.evaluateTransition("remnants_of_the_past", kyiv("2026-12-30T00:00:00"), false,
                Map.of("remnants_of_the_past", 15)).isEmpty());

        // Dec 30 with discovery + insufficient progress stays on phase 1
        assertTrue(pm.evaluateTransition("remnants_of_the_past", kyiv("2026-12-30T00:00:00"), true,
                Map.of("remnants_of_the_past", 10)).isEmpty());

        // Dec 30 with discovery + target met advances to first_hearth
        assertEquals("first_hearth",
                pm.evaluateTransition("remnants_of_the_past", kyiv("2026-12-30T00:00:00"), true,
                        Map.of("remnants_of_the_past", 15)).orElseThrow().id());
    }

    @Test
    void integralProgressMatchesExactWeights() {
        PhaseManager pm = loadManager();
        assertEquals(0, pm.computeIntegralProgressPercent(Map.of()));
        assertEquals(47, pm.computeIntegralProgressPercent(Map.of(
                "remnants_of_the_past", 15,
                "first_hearth", 20,
                "reclamation", 12
        )));
        assertEquals(100, pm.computeIntegralProgressPercent(Map.of(
                "remnants_of_the_past", 15,
                "first_hearth", 20,
                "reclamation", 30,
                "place_to_call_home", 25,
                "foundation", 10
        )));
    }

    @Test
    void epilogueOpensOnFeb3RegardlessOfUnfinishedProjects() {
        PhaseManager pm = loadManager();
        assertEquals("epilogue",
                pm.evaluateTransition("foundation", kyiv("2027-02-03T00:00:00"), true,
                        Map.of("foundation", 2)).orElseThrow().id());
    }
}
