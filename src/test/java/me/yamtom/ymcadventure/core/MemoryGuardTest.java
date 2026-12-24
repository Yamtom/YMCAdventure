package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

final class MemoryGuardTest {

    private static final int GC_THRESHOLD = 1550;
    private static final int WARN_THRESHOLD = 1850;
    private static final int RESTART_THRESHOLD = 2100;

    @Test
    void returnsOkBelowGcThreshold() {
        assertEquals(
                MemoryGuard.Decision.OK,
                MemoryGuard.evaluateDecision(900, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
        assertEquals(
                MemoryGuard.Decision.OK,
                MemoryGuard.evaluateDecision(1549, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
    }

    @Test
    void returnsSoftGcWhenAllowedAndInGcBand() {
        assertEquals(
                MemoryGuard.Decision.SOFT_GC,
                MemoryGuard.evaluateDecision(1550, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
        assertEquals(
                MemoryGuard.Decision.SOFT_GC,
                MemoryGuard.evaluateDecision(1849, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
    }

    @Test
    void returnsOkWhenGcOnCooldownInGcBand() {
        assertEquals(
                MemoryGuard.Decision.OK,
                MemoryGuard.evaluateDecision(1700, false, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
    }

    @Test
    void returnsWarnAndCriticalAtThresholdsRegardlessOfCooldown() {
        assertEquals(
                MemoryGuard.Decision.WARN,
                MemoryGuard.evaluateDecision(1850, false, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
        assertEquals(
                MemoryGuard.Decision.WARN,
                MemoryGuard.evaluateDecision(2099, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
        assertEquals(
                MemoryGuard.Decision.CRITICAL,
                MemoryGuard.evaluateDecision(2100, false, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
        assertEquals(
                MemoryGuard.Decision.CRITICAL,
                MemoryGuard.evaluateDecision(2400, true, GC_THRESHOLD, WARN_THRESHOLD, RESTART_THRESHOLD));
    }
}
