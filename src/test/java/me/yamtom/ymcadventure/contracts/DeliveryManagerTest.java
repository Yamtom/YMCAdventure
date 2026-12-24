package me.yamtom.ymcadventure.contracts;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DeliveryManagerTest {

    @Test
    void acceptsOnlyPlainUndamagedNonQuestItems() {
        assertTrue(DeliveryManager.isPlainMeta(false, false, false, false, false));
        assertFalse(DeliveryManager.isPlainMeta(true, false, false, false, false));
        assertFalse(DeliveryManager.isPlainMeta(false, true, false, false, false));
        assertFalse(DeliveryManager.isPlainMeta(false, false, true, false, false));
        assertFalse(DeliveryManager.isPlainMeta(false, false, false, true, false));
        assertFalse(DeliveryManager.isPlainMeta(false, false, false, false, true));
    }
}
