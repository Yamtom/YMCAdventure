package me.yamtom.ymcadventure.contracts;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.core.EventConfig;
import me.yamtom.ymcadventure.core.PhaseManager;
import me.yamtom.ymcadventure.npcs.DialogueManager;

class ContractsYamlTest {

    @Test
    void loadsAllContractsAndStoryQuestsWithValidReferences() throws IOException {
        EventConfig cfg;
        PhaseManager pm;
        ContractManager cm;
        DialogueManager dm;
        try (InputStream eIn = getClass().getResourceAsStream("/events/first_settlement/event.yml");
             InputStream pIn = getClass().getResourceAsStream("/events/first_settlement/phases.yml");
             InputStream cIn = getClass().getResourceAsStream("/events/first_settlement/contracts.yml");
             InputStream dIn = getClass().getResourceAsStream("/events/first_settlement/dialogues.yml")) {
            assertNotNull(eIn);
            assertNotNull(pIn);
            assertNotNull(cIn);
            assertNotNull(dIn);
            cfg = EventConfig.fromYaml(eIn);
            pm = PhaseManager.fromYaml(pIn, cfg.timezone(), cfg.calendarGates());
            cm = ContractManager.fromYaml(cIn);
            dm = DialogueManager.fromYaml(dIn);
        }

        assertEquals(25, cm.allContracts().size(), "Очікувалось 25 контрактів");
        assertEquals(3, cm.allStoryQuests().size(), "Очікувалось 3 сюжетні мініквести");

        Set<String> expectedExamples = Set.of(
                "the_cold_nights", "bread_for_settlers", "timber_for_shelter",
                "a_strong_foundation", "tools_of_the_trade", "the_missing_supplies",
                "eyes_in_the_dark", "a_forgotten_history", "the_new_harvest",
                "from_ore_to_iron"
        );
        Set<String> presentIds = cm.allContracts().stream().map(ContractDef::id).collect(Collectors.toSet());
        presentIds.addAll(cm.allStoryQuests().stream().map(ContractDef::id).collect(Collectors.toSet()));
        assertTrue(presentIds.containsAll(expectedExamples), "Бракує прикладів контрактів: " + expectedExamples);

        for (ContractDef c : cm.allContracts()) {
            assertTrue(pm.byId(c.phase()).isPresent(), "Невідома фаза " + c.phase() + " у " + c.id());
            assertTrue(dm.profile(c.npc()).isPresent(), "Невідомий NPC " + c.npc() + " у " + c.id());
            for (ContractDef.Requirement r : c.requirements()) {
                if (r.isHunt()) {
                    assertTrue(r.huntHostiles() > 0);
                } else if (r.isTag()) {
                    assertTrue(List.of("minecraft:logs", "minecraft:wool", "minecraft:planks").contains(r.materialTag()),
                            "Непідтримуваний тег " + r.materialTag() + " у " + c.id());
                } else if (!DeliveryManager.CUSTOM_ITEMS.contains(r.material())) {
                    assertNotNull(Material.matchMaterial(r.material()),
                            "Невідомий матеріал " + r.material() + " у " + c.id());
                }
            }
            for (ContractDef.RewardItem rw : c.rewards()) {
                assertNotNull(Material.matchMaterial(rw.material()),
                        "Невідомий матеріал винагороди " + rw.material() + " у " + c.id());
            }
        }

        // Перевірка сюжетного ITEM_TURNIN квесту the_missing_supplies у GUI Інтенданта
        // Перший етап триває 5 днів: крім пошуку й щоденника, там є полювання й експедиція
        List<String> firstDays = cm.availableForPhase(pm, "remnants_of_the_past", "pioneer").stream()
                .map(ContractDef::id).toList();
        assertTrue(firstDays.containsAll(List.of("night_watch", "expedition_old_road")), firstDays.toString());

        List<ContractDef> qmFirstHearth = cm.availableForPhase(pm, "first_hearth", "quartermaster");
        assertEquals(java.util.Map.of("wool", 8), qmFirstHearth.stream()
                .filter(c -> c.id().equals("wool_for_shelter")).findFirst().orElseThrow().storageEffects());
        assertEquals(java.util.Map.of("coal", 8), qmFirstHearth.stream()
                .filter(c -> c.id().equals("fuel_for_shelter")).findFirst().orElseThrow().storageEffects());
        ContractDef missingSupplies = qmFirstHearth.stream()
                .filter(c -> "the_missing_supplies".equals(c.id()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the_missing_supplies має бути доступним у Інтенданта на first_hearth"));
        assertFalse(missingSupplies.requirements().isEmpty(), "the_missing_supplies повинен мати вимоги");
        assertFalse(missingSupplies.rewards().isEmpty(), "the_missing_supplies повинен мати нагороди");
        ContractDef.Requirement cooked = cm.byId("campfire_provisions").orElseThrow().requirements().get(0);
        assertTrue(DeliveryManager.matchesRequirement(Material.COOKED_SALMON, cooked));
        assertTrue(DeliveryManager.matchesRequirement(Material.COOKED_BEEF, cooked));
        assertFalse(DeliveryManager.matchesRequirement(Material.BEEF, cooked));
        assertEquals(DeliveryManager.INVOICE, missingSupplies.requirements().get(0).material());
        for (ContractDef.Requirement r : missingSupplies.requirements()) {
            if (DeliveryManager.CUSTOM_ITEMS.contains(r.material())) continue;
            assertNotNull(Material.matchMaterial(r.material()),
                    "Невідомий матеріал вимоги " + r.material() + " у the_missing_supplies");
        }
        for (ContractDef.RewardItem rw : missingSupplies.rewards()) {
            assertNotNull(Material.matchMaterial(rw.material()),
                    "Невідомий матеріал нагороди " + rw.material() + " у the_missing_supplies");
        }
    }

    private record LoadedData(PhaseManager pm, ContractManager cm) {}

    private LoadedData loadData() throws IOException {
        try (InputStream eIn = getClass().getResourceAsStream("/events/first_settlement/event.yml");
             InputStream pIn = getClass().getResourceAsStream("/events/first_settlement/phases.yml");
             InputStream cIn = getClass().getResourceAsStream("/events/first_settlement/contracts.yml")) {
            EventConfig cfg = EventConfig.fromYaml(eIn);
            return new LoadedData(
                    PhaseManager.fromYaml(pIn, cfg.timezone(), cfg.calendarGates()),
                    ContractManager.fromYaml(cIn)
            );
        }
    }

    private static int emeraldReward(ContractDef c) {
        return c.rewards().stream()
                .filter(r -> "minecraft:emerald".equals(r.material()))
                .mapToInt(ContractDef.RewardItem::amount)
                .sum();
    }

    @Test
    void noContractOrQuestLeaksProgressToFuturePhases() throws IOException {
        LoadedData data = loadData();
        List<ContractDef> all = new java.util.ArrayList<>(data.cm().allContracts());
        all.addAll(data.cm().allStoryQuests());
        for (ContractDef c : all) {
            int ownOrder = data.pm().byId(c.phase()).orElseThrow().order();
            for (String targetPhase : c.progressEffects().keySet()) {
                int targetOrder = data.pm().byId(targetPhase).orElseThrow().order();
                assertTrue(targetOrder <= ownOrder,
                        c.id() + " (phase " + c.phase() + ") не повинен нараховувати прогрес у майбутню фазу " + targetPhase);
            }
        }
    }

    @Test
    void emeraldRewardsScaleFairlyAcrossContracts() throws IOException {
        LoadedData data = loadData();
        ContractDef wool = data.cm().byId("wool_for_shelter").orElseThrow();
        ContractDef fuel = data.cm().byId("fuel_for_shelter").orElseThrow();
        assertTrue(wool.cooldownHours() >= 12, "wool_for_shelter має мати cooldown >= 12 год");
        assertTrue(fuel.cooldownHours() >= 12, "fuel_for_shelter має мати cooldown >= 12 год");

        ContractDef iron = data.cm().byId("from_ore_to_iron").orElseThrow();
        ContractDef weeklyIron = data.cm().byId("weekly_iron_order").orElseThrow();
        assertTrue(emeraldReward(iron) >= 10, "from_ore_to_iron має давати >= 10 смарагдів");
        assertTrue(emeraldReward(weeklyIron) >= 8, "weekly_iron_order має давати >= 8 смарагдів");
    }

    @Test
    void allExpeditionSitesStayComfortablyInsideBorderFromOutpost() throws IOException {
        LoadedData data = loadData();
        for (ContractDef c : data.cm().allContracts()) {
            if (c.site() == null) continue;
            int[] t = c.site().target(-560, 144, 2000);
            assertTrue(Math.abs(t[0]) <= 900 && Math.abs(t[1]) <= 900,
                    "Експедиція " + c.id() + " занадто близько до межі світу: (" + t[0] + ", " + t[1] + ")");
        }
    }

    @Test
    void boardSortingPrioritizesScarceResourcesAndCurrentPhase() throws IOException {
        LoadedData data = loadData();
        List<ContractDef> raw = data.cm().availableForPhase(data.pm(), "place_to_call_home", null);
        List<ContractDef> sorted = ContractManager.sortForBoard(
                raw, data.pm(), "place_to_call_home", Set.of("iron"));

        // Перші картки — ті, що дають дефіцитне залізо; спершу з поточної фази (from_ore_to_iron)
        assertEquals("from_ore_to_iron", sorted.get(0).id());
        assertTrue(sorted.get(1).storageEffects().containsKey("iron"));
        assertTrue(sorted.get(2).storageEffects().containsKey("iron"));

        // Одразу після дефіцитних — решта контрактів поточної фази
        assertEquals("place_to_call_home", sorted.get(3).phase());

        // Старі пригоди — в самому кінці дошки
        ContractDef last = sorted.get(sorted.size() - 1);
        assertEquals("ADVENTURE", last.category());
        assertNotEquals("place_to_call_home", last.phase());
    }
}
