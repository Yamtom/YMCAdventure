package me.yamtom.ymcadventure.contracts;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import me.yamtom.ymcadventure.core.EventLifecycleState;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeliveryRecoveryTest {
    private static final String EVENT = "first_settlement";
    private static final String OUTPOST = "first_outpost";

    @TempDir Path directory;

    @Test
    void failedSettlementWriteRollsBackLedgerCooldownAndHuntThenResumesExactlyOnce() throws Exception {
        Path file = directory.resolve("delivery.db");
        UUID player = UUID.randomUUID();
        var plan = new DeliveryManager.DeliveryPlan("hunt", "SUPPLY", "Tester", 30,
                List.of(new DeliveryManager.DeliveryLine("minecraft:wool", 8)), Map.of("wool", 8),
                Map.of("first_hearth", 1), List.of(), 3);
        var pending = new PersistenceManager.PendingDelivery(EVENT, player, "receipt", JsonMini.toJson(plan), false);
        try (var db = open(file)) {
            seed(db);
            db.saveQuestProgress(new PersistenceManager.QuestProgressRecord(player, "hunt", 3, 3, true, "[]", 28));
            db.prepareDelivery(pending);
            injectFailure(file);
            var manager = new DeliveryManager(EVENT, OUTPOST, db);
            assertThrows(IllegalStateException.class, () -> manager.commitDelivery(pending, plan));
            assertFalse(db.pendingDelivery(EVENT, player).orElseThrow().committed());
            assertEquals(0, db.countLedgerRows());
            assertNull(db.getLastCompletionTime(player, "hunt"));
            assertEquals(0, db.countPlayerCompletions(player));
            assertEquals(3, db.loadQuestProgress(player, "hunt").orElseThrow().progress());
            assertEquals("{}", db.loadSettlement(OUTPOST).orElseThrow().storageJson());
        }
        sql(file, "DROP TRIGGER reject_settlement");
        try (var db = open(file)) {
            var stored = db.pendingDelivery(EVENT, player).orElseThrow();
            assertEquals(DeliveryManager.Recovery.CANCEL, DeliveryManager.recoveryAction(stored, null));
            assertEquals(DeliveryManager.Recovery.COMMIT, DeliveryManager.recoveryAction(stored, "receipt"));
            var manager = new DeliveryManager(EVENT, OUTPOST, db);
            manager.commitDelivery(stored, JsonMini.read(stored.payload(), DeliveryManager.DeliveryPlan.class));
            manager.commitDelivery(stored, plan);
            var committed = db.pendingDelivery(EVENT, player).orElseThrow();
            assertEquals(DeliveryManager.Recovery.PAY, DeliveryManager.recoveryAction(committed, "receipt"));
            assertEquals(DeliveryManager.Recovery.FINISH, DeliveryManager.recoveryAction(committed, "receipt:paid"));
            assertEquals(DeliveryManager.Recovery.INCONSISTENT, DeliveryManager.recoveryAction(committed, null));
            assertEquals(1, db.countLedgerRows());
            assertEquals(1, db.countPlayerCompletions(player));
            assertEquals(30L, db.getLastCompletionTime(player, "hunt"));
            assertFalse(db.loadQuestProgress(player, "hunt").orElseThrow().completed());
            assertEquals(Map.of("wool", 8), JsonMini.readIntMap(db.loadSettlement(OUTPOST).orElseThrow().storageJson()));
            db.clearDelivery(committed);
            assertTrue(db.pendingDelivery(EVENT, player).isEmpty());
        }
    }

    @Test
    void diaryRollsBackOnWriteFailureAndRepairsOldPersonalOnlyFragmentAfterRestart() throws Exception {
        Path file = directory.resolve("diary.db");
        UUID player = UUID.randomUUID();
        try (var db = open(file)) {
            seed(db);
            injectFailure(file);
            var manager = new DeliveryManager(EVENT, OUTPOST, db);
            assertThrows(IllegalStateException.class,
                    () -> manager.recordFragment(player, "frag_1", 3, Instant.ofEpochSecond(5), null));
            assertTrue(db.loadQuestProgress(player, "a_forgotten_history").isEmpty());
            db.saveQuestProgress(new PersistenceManager.QuestProgressRecord(
                    player, "a_forgotten_history", 1, 3, false, "[\"frag_1\"]", 6));
        }
        sql(file, "DROP TRIGGER reject_settlement");
        try (var db = open(file)) {
            var manager = new DeliveryManager(EVENT, OUTPOST, db);
            var repaired = manager.recordFragment(player, "frag_1", 3, Instant.ofEpochSecond(7), null);
            assertFalse(repaired.personalAdded());
            assertTrue(repaired.sharedAdded());
            assertFalse(manager.recordFragment(player, "frag_2", 3, Instant.ofEpochSecond(8), null).sharedComplete());
            assertTrue(manager.recordFragment(player, "frag_3", 3, Instant.ofEpochSecond(9), null).sharedComplete());
            assertFalse(manager.recordFragment(player, "frag_3", 3, Instant.ofEpochSecond(10), null).sharedAdded());
            assertEquals(5, JsonMini.readIntMap(db.loadSettlement(OUTPOST).orElseThrow().phaseProgressJson())
                    .get("remnants_of_the_past"));
        }
    }

    @Test
    void boardOpenedBeforePauseCannotSubmitAndReloadInvalidatesIt() {
        assertTrue(ContractGui.acceptsClick(state(EventLifecycleState.ACTIVE, "first_hearth"), "first_hearth", 1, 1));
        assertFalse(ContractGui.acceptsClick(state(EventLifecycleState.PAUSED, "first_hearth"), "first_hearth", 1, 1));
        assertFalse(ContractGui.acceptsClick(state(EventLifecycleState.ACTIVE, "first_hearth"), "first_hearth", 1, 2));
        assertFalse(ContractGui.acceptsClick(state(EventLifecycleState.ACTIVE, "reclamation"), "first_hearth", 1, 1));
        assertTrue(ContractGui.acceptsClick(state(EventLifecycleState.PERSISTENT, "epilogue"), "epilogue", 2, 2));
    }

    private PersistenceManager.EventStateRecord state(EventLifecycleState state, String phase) {
        return new PersistenceManager.EventStateRecord(EVENT, state, phase, 1, false, "AUTO", "{}", 1);
    }

    private PersistenceManager open(Path file) {
        var db = new PersistenceManager(file.toFile(), Logger.getLogger("first-settlement-test"));
        db.open();
        return db;
    }

    private void seed(PersistenceManager db) {
        db.saveSettlement(new PersistenceManager.SettlementRecord(
                OUTPOST, null, "adventure", 0, 64, 0, true, 1L, null, "{}", "{}", "[]", true));
    }

    private void injectFailure(Path file) throws Exception {
        sql(file, "CREATE TRIGGER reject_settlement BEFORE UPDATE ON settlement_state "
                + "BEGIN SELECT RAISE(ABORT, 'test failure'); END");
    }

    private void sql(Path file, String query) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement()) {
            statement.execute(query);
        }
    }
}
