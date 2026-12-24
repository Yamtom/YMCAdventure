package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import me.yamtom.ymcadventure.contracts.ContractDef;
import me.yamtom.ymcadventure.contracts.ContractManager;

class ResourceEconomyTest {

    private static final String DIR = "/events/first_settlement/";

    @Test
    void shortageIsDescribedInWords() {
        assertEquals("ще багато", ResourceEconomy.amountWord(90, 100));
        assertEquals("ще багато", ResourceEconomy.amountWord(250, 100));
        assertEquals("ще близько половини", ResourceEconomy.amountWord(50, 100));
        assertEquals("вже небагато", ResourceEconomy.amountWord(10, 100));
        assertEquals("ще багато", ResourceEconomy.amountWord(5, 0));
    }

    @Test
    void stageCostsNeverExceedPhaseQuota() {
        Map<String, Integer> quota = Map.of("timber", 100, "wool", 5);
        Map<String, Integer> cost = ResourceEconomy.stageCost(quota, 4, 3);
        assertEquals(Map.of("timber", 8), cost);
        assertTrue(ResourceEconomy.canAfford(Map.of("timber", 8), cost));
        assertFalse(ResourceEconomy.canAfford(Map.of("timber", 7), cost));
    }

    @Test
    void surplusFromEarlierPhasesCounts() {
        List<Map<String, Integer>> quotas = List.of(Map.of("timber", 50), Map.of("timber", 70, "food", 10));
        assertEquals(Map.of("timber", 20, "food", 10),
                ResourceEconomy.missing(quotas, Map.of("delivered:timber", 100)));
        assertTrue(ResourceEconomy.missing(quotas, Map.of("delivered:timber", 130, "delivered:food", 10)).isEmpty());
    }

    /** Навіть один гравець, здаючи все за кулдаунами, встигає закрити квоту кожної фази. */
    @Test
    void soloPlayerCanMeetEveryQuotaInTime() throws IOException {
        try (InputStream e = getClass().getResourceAsStream(DIR + "event.yml");
             InputStream p = getClass().getResourceAsStream(DIR + "phases.yml");
             InputStream c = getClass().getResourceAsStream(DIR + "contracts.yml")) {
            EventConfig cfg = EventConfig.fromYaml(e);
            PhaseManager pm = PhaseManager.fromYaml(p, cfg.timezone(), cfg.calendarGates());
            ContractManager cm = ContractManager.fromYaml(c);
            ActivityScaler scaler = new ActivityScaler(cfg);
            List<Map<String, Integer>> quotas = new ArrayList<>();
            for (PhaseDef phase : pm.allPhases()) {
                if (phase.isEpilogue()) continue;
                quotas.add(ResourceEconomy.onlySourced(
                        scaler.scaleForPhase(1, phase), cm.storageSources(pm, phase.id())));
                Map<String, Integer> delivered = new java.util.HashMap<>();
                for (ContractDef def : cm.allContracts()) {
                    if (!pm.isPhaseUnlocked(phase.id(), def.phase())) continue;
                    PhaseDef from = pm.byId(def.phase()).orElseThrow();
                    long hours = 24 * (ChronoUnit.DAYS.between(from.startDate(), phase.endDate()) + 1);
                    int times = (int) (hours / Math.max(1, def.cooldownHours()));
                    def.storageEffects().forEach((k, v) ->
                            delivered.merge(ResourceEconomy.DELIVERED_PREFIX + k, v * times, Integer::sum));
                }
                assertEquals(Map.of(), ResourceEconomy.missing(quotas, delivered), phase.id());
            }
        }
    }
}
