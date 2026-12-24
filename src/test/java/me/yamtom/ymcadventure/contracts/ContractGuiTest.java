package me.yamtom.ymcadventure.contracts;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class ContractGuiTest {

    @Test
    void usesSpecificTargetIconsAcrossContracts() throws IOException {
        ContractManager cm;
        try (InputStream cIn = getClass().getResourceAsStream("/events/first_settlement/contracts.yml")) {
            assertNotNull(cIn);
            cm = ContractManager.fromYaml(cIn);
        }

        assertEquals(Material.COMPASS, ContractGui.iconMaterial(cm.byId("expedition_old_road").orElseThrow()));
        assertEquals(Material.COMPASS, ContractGui.iconMaterial(cm.byId("expedition_lost_mine").orElseThrow()));
        assertEquals(Material.COBWEB, ContractGui.iconMaterial(cm.byId("spider_nests").orElseThrow()));
        assertEquals(Material.IRON_SWORD, ContractGui.iconMaterial(cm.byId("eyes_in_the_dark").orElseThrow()));
        assertEquals(Material.WHITE_WOOL, ContractGui.iconMaterial(cm.byId("wool_for_shelter").orElseThrow()));
        assertEquals(Material.COAL, ContractGui.iconMaterial(cm.byId("fuel_for_shelter").orElseThrow()));
        assertEquals(Material.IRON_PICKAXE, ContractGui.iconMaterial(cm.byId("tools_of_the_trade").orElseThrow()));
        assertEquals(Material.LANTERN, ContractGui.iconMaterial(cm.byId("lantern_watch").orElseThrow()));
        assertEquals(Material.IRON_INGOT, ContractGui.iconMaterial(cm.byId("from_ore_to_iron").orElseThrow()));
        assertEquals(Material.WHEAT, ContractGui.iconMaterial(cm.byId("the_new_harvest").orElseThrow()));
        assertEquals(Material.COOKED_BEEF, ContractGui.iconMaterial(cm.byId("campfire_provisions").orElseThrow()));
        assertEquals(Material.PAPER, ContractGui.iconMaterial(cm.byId("the_missing_supplies").orElseThrow()));

        Set<Material> distinct = new HashSet<>();
        for (ContractDef c : cm.allContracts()) {
            distinct.add(ContractGui.iconMaterial(c));
        }
        assertTrue(distinct.size() >= 10, "Очікувалось >= 10 різних іконок, отримано: " + distinct.size());
    }

    @Test
    void wrapsLongUkrainianSpeechCleanly() {
        String text = "Ферму ще не збудовано, тому я поки біля криниці. Принесеш припасів — майстри візьмуться до неї.";
        List<String> lines = ContractGui.wrapText(text, 34);
        assertTrue(lines.size() >= 3);
        for (String line : lines) {
            assertTrue(line.length() <= 34, "Рядок занадто довгий: " + line);
        }
        assertEquals(text, String.join(" ", lines));
        assertTrue(ContractGui.wrapText("", 34).isEmpty());
    }
}
