package me.yamtom.ymcadventure.npcs;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.core.PersistenceManager;

class DialogueManagerTest {

    @Test
    void loadsAllSixNpcProfilesAndProducesDiegeticLines() throws IOException {
        DialogueManager dm;
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/dialogues.yml")) {
            assertNotNull(in);
            dm = DialogueManager.fromYaml(in);
        }

        Set<String> expected = Set.of("pioneer", "quartermaster", "carpenter", "farmer", "blacksmith", "steward");
        assertEquals(expected, dm.allProfiles().keySet());
        assertEquals(3, dm.fragments().size());
        assertFalse(dm.starterLetter().pages().isEmpty());

        PersistenceManager.SettlementRecord lowTimber = new PersistenceManager.SettlementRecord(
                "first_outpost", null, "adventure", 200, 70, 200, true, 0L, null,
                "{\"timber\":10,\"stone\":500}", "{}", "[]", true);
        String qmLine = dm.pickLine("quartermaster", "reclamation", lowTimber, false);
        assertFalse(qmLine.isBlank());
        assertFalse(qmLine.contains("%"), "Дієгетичний діалог не повинен містити сирі відсотки прогресу");

        String carpActive = dm.pickLine("carpenter", "reclamation", lowTimber, true);
        assertTrue(carpActive.contains("Робота кипить"));
    }
}
