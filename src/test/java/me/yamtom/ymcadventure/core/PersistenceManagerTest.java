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

    @Test
    void founderSnapshotExcludesLateAndOtherEventContractsAndSurvivesReopen() {
        File db = tempDir.resolve("founders.db").toFile();
        UUID founder = UUID.randomUUID();
        UUID latePlayer = UUID.randomUUID();
        String event = "first_settlement";
        try (PersistenceManager pm = new PersistenceManager(db, Logger.getLogger("test"))) {
            pm.open();
            pm.recordPlayerSeen(founder, "Founder", 1L);
            pm.recordPlayerSeen(latePlayer, "Late", 1L);
            pm.recordStoryContribution(event, "story:outpost", founder, 10L);
            pm.recordStoryContribution(event, "story:diary", founder, 11L);
            pm.recordStoryContribution(event, "story:diary", founder, 12L);
            pm.recordContractCompletion(event, "supply", founder, 1, 12L);
            for (long time : List.of(10L, 11L, 12L)) {
                pm.recordContractCompletion(event, "supply", latePlayer, 1, time);
            }
            assertEquals(1, pm.countPlayerCompletions(founder));
            assertEquals(3, pm.countPlayerCompletions(latePlayer));
            pm.recordContractCompletion("other_event", "supply", latePlayer, 1, 11L);
            pm.recordContractCompletion(event, "charter", latePlayer, 1, 20L);
            var snapshot = pm.freezeFounders(event, 20L, 3);
            assertEquals(java.util.Set.of(founder.toString()), snapshot.eligible());
            assertEquals(Map.of("Founder", 3, "Late", 1), snapshot.contributors());
        }
        try (PersistenceManager pm = new PersistenceManager(db, Logger.getLogger("test"))) {
            pm.open();
            pm.recordContractCompletion(event, "charter", latePlayer, 1, 30L);
            var snapshot = pm.freezeFounders(event, 40L, 1);
            assertEquals(java.util.Set.of(founder.toString()), snapshot.eligible());
            assertEquals(Map.of("Founder", 3, "Late", 1), snapshot.contributors());
        }
    }

    @Test
    void groupsUkrainianSpellingsAndIgnoresVotesOutsideWindow() {
        File db = tempDir.resolve("votes.db").toFile();
        try (PersistenceManager pm = new PersistenceManager(db, Logger.getLogger("test"))) {
            pm.open();
            UUID first = UUID.randomUUID();
            pm.recordNameVote(UUID.randomUUID(), "Зарано", 9);
            pm.recordNameVote(first, "Перше Вогнище", 10);
            pm.recordNameVote(UUID.randomUUID(), "  перше    вогнище  ", 11);
            pm.recordNameVote(UUID.randomUUID(), "Запізно", 20);
            assertEquals(Map.of("Перше Вогнище", 2), pm.tallyNameVotes(10, 20));
            pm.recordNameVote(first, "Перша Вежа", 12);
            assertEquals(List.of("перше вогнище", "Перша Вежа"), List.copyOf(pm.tallyNameVotes(10, 20).keySet()));
        }
    }
}
