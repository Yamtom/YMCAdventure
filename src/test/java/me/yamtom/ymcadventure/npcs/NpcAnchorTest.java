package me.yamtom.ymcadventure.npcs;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.settlements.NbtStructureLoader;

/** Житель у зведеній споруді з'являється на висоті {@code originY + 1}: на кожній стадії там має бути вільно. */
class NpcAnchorTest {

    @Test
    void everyNpcSpawnPointIsFreeOnEveryStage() throws IOException {
        List<String> problems = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/dialogues.yml")) {
            for (DialogueManager.NpcProfile p : DialogueManager.fromYaml(in).allProfiles().values()) {
                check(problems, p.role(), p.buildingId(), p.offsetX(), p.offsetZ(), 0);
            }
        }
        // Тимчасовий табір біля криниці (NPCManager.resolveAnchor), криниця на будь-якій стадії
        check(problems, "farmer-camp", "well_plaza", 7.5, 4.5, 0);
        check(problems, "blacksmith-camp", "well_plaza", 1.5, 6.5, 0);
        assertTrue(problems.isEmpty(), String.join("; ", problems));
    }

    private void check(List<String> problems, String who, String building, double ox, double oz, int fromStage)
            throws IOException {
        String[] stages = {"00_ruin", "01_prep", "02_building", "03_complete"};
        for (int s = fromStage; s < stages.length; s++) {
            String path = "/events/first_settlement/structures/" + building + "/" + stages[s] + ".nbt";
            try (InputStream in = getClass().getResourceAsStream(path)) {
                NbtStructureLoader.StructureData data = NbtStructureLoader.load(in);
                for (int y = 0; y <= 2; y++) {
                    String state = at(data, (int) ox, y, (int) oz);
                    boolean air = state.equals("minecraft:air");
                    boolean passable = air || state.matches("minecraft:(wheat|carrots).*");
                    if (y > 0 && !passable) {
                        problems.add(who + " " + stages[s] + " y=" + y + " " + state);
                    }
                }
            }
        }
    }

    @Test
    void leashRescuesFromBothRoofsAndPits() {
        assertFalse(NPCManager.needsLeashTeleport(0.0, 70.0, 70.0));
        assertFalse(NPCManager.needsLeashTeleport(1.0, 68.5, 70.0));
        assertFalse(NPCManager.needsLeashTeleport(1.0, 72.0, 70.0));
        assertFalse(NPCManager.needsLeashTeleport(1.0, 68.0, 70.0));
        assertTrue(NPCManager.needsLeashTeleport(150.0, 70.0, 70.0));
        assertTrue(NPCManager.needsLeashTeleport(1.0, 72.5, 70.0));
        assertTrue(NPCManager.needsLeashTeleport(1.0, 67.5, 70.0));
    }

    private static String at(NbtStructureLoader.StructureData data, int x, int y, int z) {
        return data.blocks().stream().filter(b -> b.x() == x && b.y() == y && b.z() == z)
                .map(NbtStructureLoader.PlacedBlock::blockState).findFirst().orElse("minecraft:air");
    }
}
