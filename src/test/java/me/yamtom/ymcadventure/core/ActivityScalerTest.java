package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStream;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ActivityScalerTest {

    private EventConfig loadConfig() {
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/event.yml")) {
            return EventConfig.fromYaml(in);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void baselineAtFourPlayersIsExact() {
        ActivityScaler scaler = new ActivityScaler(loadConfig());
        assertEquals(1.0, scaler.multiplier(4), 1e-9);
        assertEquals(1.0, scaler.multiplier(0), 1e-9); // defaults to 4 when 0 observed
        Map<String, Integer> total = scaler.scaleTotal(4);
        assertEquals(512, total.get("timber"));
        assertEquals(768, total.get("stone"));
        assertEquals(256, total.get("food"));
        assertEquals(64, total.get("iron"));
        assertEquals(96, total.get("wool"));
        assertEquals(128, total.get("coal"));
    }

    @Test
    void scalesMonotonicallyAndClampsBounds() {
        ActivityScaler scaler = new ActivityScaler(loadConfig());
        assertEquals(1, scaler.resolvePlayerCount(-5));
        assertEquals(20, scaler.resolvePlayerCount(100));
        int p1 = scaler.scaleTotal(1).get("timber");
        int p4 = scaler.scaleTotal(4).get("timber");
        int p10 = scaler.scaleTotal(10).get("timber");
        int p20 = scaler.scaleTotal(20).get("timber");
        assertEquals(Math.round(512 * Math.pow(0.25, 0.65)), p1);
        assertEquals(512, p4);
        assertEquals(Math.round(512 * Math.pow(2.5, 0.65)), p10);
        assertEquals(Math.round(512 * Math.pow(5.0, 0.65)), p20);
    }
}
