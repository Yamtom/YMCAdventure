package me.yamtom.ymcadventure.settlements;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConstructionRecoveryTest {
    @TempDir Path directory;

    @Test
    void reopenedBatchCanReplayAnUnsavedSliceButStopsOnNewEdits() {
        Path file = directory.resolve("construction.db");
        String expected = "=minecraft:oak_log[axis=y]";
        String target = "minecraft:stripped_oak_log[axis=y]";
        try (var db = new PersistenceManager(file.toFile(), Logger.getLogger("test"))) {
            db.open();
            db.savePlotSnapshot("house", JsonMini.toJson(Map.of("0,1,0", expected)), 1);
            db.saveConstruction(new PersistenceManager.ConstructionRecord(
                    "house", "outpost", "house_north", 0, 64, 0, 0, 1, 2, "BUILDING", 2L, 64, 0, null));
        }
        try (var db = new PersistenceManager(file.toFile(), Logger.getLogger("test"))) {
            db.open();
            assertEquals(64, db.loadAllConstructions("outpost").getFirst().stepCursor());
            String baseline = JsonMini.readStringMap(db.loadPlotSnapshot("house").orElseThrow()).get("0,1,0");
            assertFalse(ConstructionQueue.conflictsWithPlan(baseline, target, target, false, false));
            assertFalse(ConstructionQueue.conflictsWithPlan(baseline, "minecraft:oak_log[axis=y]", target, false, false));
            assertTrue(ConstructionQueue.conflictsWithPlan(baseline, "minecraft:oak_log[axis=x]", target, false, false));
            assertTrue(ConstructionQueue.conflictsWithPlan(baseline, "minecraft:air", target, false, false));
            assertTrue(ConstructionQueue.conflictsWithPlan(baseline, target, target, true, false));
            assertFalse(ConstructionQueue.conflictsWithPlan("minecraft:oak_log", "minecraft:oak_log[axis=y]", target, false, false));
        }
    }

    @Test
    void failedChunkNotifiesCallerAndNextAttemptCompletes() {
        var attempts = new AtomicInteger();
        var failures = new AtomicInteger();
        var failed = new CompletableFuture<Void>();
        SettlementLocator.finishChunkLoad(failed, Runnable::run, error -> {
            attempts.incrementAndGet();
            if (error != null) failures.incrementAndGet();
        });
        failed.completeExceptionally(new IllegalStateException("cannot read chunk"));
        SettlementLocator.finishChunkLoad(CompletableFuture.completedFuture(null), Runnable::run, error -> {
            attempts.incrementAndGet();
            if (error != null) failures.incrementAndGet();
        });
        assertEquals(2, attempts.get());
        assertEquals(1, failures.get());
    }
}
