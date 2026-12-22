package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PersistenceManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void persistsAndRecoversAllStateAcrossReopen() {
        File db = tempDir.resolve("test.db").toFile();
        UUID p1 = UUID.randomUUID();

        try (PersistenceManager pm = new PersistenceManager(db, Logger.getLogger("test"))) {
            pm.open();
            pm.saveEventState(new PersistenceManager.EventStateRecord(
                    "first_settlement", EventLifecycleState.ACTIVE, "first_hearth",
                    1000L, false, "AUTO", "{\"timber\":128}", 1005L));
            pm.recordPlayerSeen(p1, ".BedrockFriend", 2000L);
            pm.recordContractCompletion("first_settlement", "timber_for_shelter", p1, 64, 2001L);
            pm.appendLedger(2001L, "first_settlement", "central", "contracts", p1, "minecraft:oak_log", "timber", 64, "timber_for_shelter");
            pm.saveConstruction(new PersistenceManager.ConstructionRecord(
                    "warehouse", "central", "warehouse", 10, 64, 20, 0, 1, 2, "WAITING_DELAY", 5000L, 12, 0, null));
            pm.recordNameVote(p1, "Світлий Форпост", 2100L);
            pm.flush();
        }

        try (PersistenceManager pm2 = new PersistenceManager(db, Logger.getLogger("test"))) {
            pm2.open();
            PersistenceManager.EventStateRecord es = pm2.loadEventState("first_settlement").orElseThrow();
            assertEquals(EventLifecycleState.ACTIVE, es.lifecycleState());
            assertEquals("first_hearth", es.currentPhaseId());
            assertEquals(1, pm2.countActivePlayersSince(1500L));
            assertEquals(1, pm2.countPlayerCompletions(p1));
            assertEquals(1, pm2.countLedgerRows());
            List<PersistenceManager.ConstructionRecord> cons = pm2.loadAllConstructions("central");
            assertEquals(1, cons.size());
            assertEquals(12, cons.getFirst().stepCursor());
            Map<String, Integer> votes = pm2.tallyNameVotes();
            assertEquals(1, votes.get("Світлий Форпост"));
            assertTrue(pm2.getContributors(1).containsKey(".BedrockFriend"));
        }
    }
}
