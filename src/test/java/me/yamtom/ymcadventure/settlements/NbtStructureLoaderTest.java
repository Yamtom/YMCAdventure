package me.yamtom.ymcadventure.settlements;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class NbtStructureLoaderTest {

    @Test
    void loadsAll32StructuresWithDataVersion5023AndValidOrdering() throws IOException {
        int count = 0;
        for (SettlementState.PlotDef plot : SettlementState.GENERAL_PLAN) {
            for (String stage : ConstructionQueue.STAGE_NAMES) {
                String path = "/events/first_settlement/structures/" + plot.structureType() + "/" + stage + ".nbt";
                try (InputStream in = getClass().getResourceAsStream(path)) {
                    assertNotNull(in, "Відсутній файл структури: " + path);
                    NbtStructureLoader.StructureData data = NbtStructureLoader.load(in);
                    assertEquals(5023, data.dataVersion(), "Невірний DataVersion у " + path);
                    assertTrue(data.sizeX() > 0 && data.sizeY() > 0 && data.sizeZ() > 0, "Некоректний розмір у " + path);
                    assertFalse(data.blocks().isEmpty(), "Порожній список блоків у " + path);

                    for (NbtStructureLoader.PlacedBlock b : data.blocks()) {
                        assertTrue(b.x() >= 0 && b.x() < data.sizeX(), "X поза межами у " + path);
                        assertTrue(b.y() >= 0 && b.y() < data.sizeY(), "Y поза межами у " + path);
                        assertTrue(b.z() >= 0 && b.z() < data.sizeZ(), "Z поза межами у " + path);
                        assertTrue(b.blockState().startsWith("minecraft:"), "Очікувався minecraft: стан у " + path);
                    }

                    // Перевірка 2-прохідного сортування: жоден несучий блок не має йти після залежного
                    List<NbtStructureLoader.PlacedBlock> ordered = data.orderedForPlacement();
                    assertEquals(data.blocks().size(), ordered.size());
                    boolean seenDependent = false;
                    for (NbtStructureLoader.PlacedBlock b : ordered) {
                        if (b.isDependent()) {
                            seenDependent = true;
                        } else if (seenDependent) {
                            fail("Несучий блок " + b.blockState() + " опинився після залежного у " + path);
                        }
                    }
                    count++;
                }
            }
        }
        assertEquals(32, count, "Очікувалось рівно 32 .nbt файли (8 споруд × 4 стадії)");
    }

    /** Фрагмент щоденника можна знайти на будь-якій стадії споруди (див. onInteractBlock). */
    @Test
    void everyStageOfFragmentPlotsKeepsAHidingPlace() throws IOException {
        for (String plot : List.of("well_plaza", "watchtower", "warehouse")) {
            for (String stage : ConstructionQueue.STAGE_NAMES) {
                String path = "/events/first_settlement/structures/" + plot + "/" + stage + ".nbt";
                try (InputStream in = getClass().getResourceAsStream(path)) {
                    boolean found = NbtStructureLoader.load(in).blocks().stream().anyMatch(b ->
                            b.blockState().matches("minecraft:(barrel|chest|lectern)(\\[.*)?")
                                    && Math.abs(b.x() - 3) <= 6 && Math.abs(b.z() - 3) <= 6);
                    assertTrue(found, "Немає схованки: " + plot + "/" + stage);
                }
            }
        }
    }

    @Test
    void rotatesCoordinatesDeterministically() {
        assertArrayEquals(new int[]{2, 3}, NbtStructureLoader.rotatePos(2, 3, 10, 8, 0));
        assertArrayEquals(new int[]{4, 2}, NbtStructureLoader.rotatePos(2, 3, 10, 8, 90));
        assertArrayEquals(new int[]{7, 4}, NbtStructureLoader.rotatePos(2, 3, 10, 8, 180));
        assertArrayEquals(new int[]{3, 7}, NbtStructureLoader.rotatePos(2, 3, 10, 8, 270));
    }

    @Test
    void rotatedDimensionsSwapOn90And270() {
        assertEquals(11, ConstructionQueue.rotatedSizeX(11, 9, 0));
        assertEquals(9, ConstructionQueue.rotatedSizeZ(11, 9, 0));
        assertEquals(9, ConstructionQueue.rotatedSizeX(11, 9, 90));
        assertEquals(11, ConstructionQueue.rotatedSizeZ(11, 9, 90));
        assertEquals(11, ConstructionQueue.rotatedSizeX(11, 9, 180));
        assertEquals(9, ConstructionQueue.rotatedSizeZ(11, 9, 180));
        assertEquals(9, ConstructionQueue.rotatedSizeX(11, 9, 270));
        assertEquals(11, ConstructionQueue.rotatedSizeZ(11, 9, 270));
        assertEquals(9, ConstructionQueue.rotatedSizeX(11, 9, -90));
        assertEquals(11, ConstructionQueue.rotatedSizeZ(11, 9, -90));
    }
}
