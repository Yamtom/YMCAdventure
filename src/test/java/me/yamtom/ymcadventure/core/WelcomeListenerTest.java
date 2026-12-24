package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class WelcomeListenerTest {

    @Test
    void seasonHeaderAndNameMatchSchedule() {
        assertEquals("&e&lПролог", WelcomeListener.seasonHeader(LocalDate.of(2026, 12, 24)));
        assertEquals("&6The First Hearth", WelcomeListener.seasonName(LocalDate.of(2026, 12, 24)));

        assertEquals("&6&lСезон I", WelcomeListener.seasonHeader(LocalDate.of(2026, 12, 25)));
        assertEquals("&6&lСезон I", WelcomeListener.seasonHeader(LocalDate.of(2027, 2, 28)));
        assertEquals("&6The First Hearth", WelcomeListener.seasonName(LocalDate.of(2027, 1, 15)));

        assertEquals("&a&lСезон II", WelcomeListener.seasonHeader(LocalDate.of(2027, 3, 1)));
        assertEquals("&aThe Roads of Spring", WelcomeListener.seasonName(LocalDate.of(2027, 4, 10)));

        assertEquals("&b&lСезон III", WelcomeListener.seasonHeader(LocalDate.of(2027, 7, 1)));
        assertEquals("&bBeyond the Horizon", WelcomeListener.seasonName(LocalDate.of(2027, 8, 31)));

        assertEquals("&d&lСезон IV", WelcomeListener.seasonHeader(LocalDate.of(2027, 10, 5)));
        assertEquals("&dThe Forgotten Kingdoms", WelcomeListener.seasonName(LocalDate.of(2027, 11, 30)));

        assertEquals("&f&lСезон V", WelcomeListener.seasonHeader(LocalDate.of(2027, 12, 1)));
        assertEquals("&fThe Longest Night", WelcomeListener.seasonName(LocalDate.of(2027, 12, 31)));

        assertEquals("&6&lYMC Adventure", WelcomeListener.seasonHeader(LocalDate.of(2028, 1, 1)));
        assertEquals("&eAdventure SMP", WelcomeListener.seasonName(LocalDate.of(2028, 1, 1)));
    }

    @Test
    void lootrTitleDetectionMatchesLootChestsOnly() {
        assertTrue(LootrSoundFixListener.isLootrTitle("Скриня зі здобиччю"));
        assertTrue(LootrSoundFixListener.isLootrTitle("✦ Скриня зі здобиччю (1)"));
        assertFalse(LootrSoundFixListener.isLootrTitle("Скриня"));
        assertFalse(LootrSoundFixListener.isLootrTitle(null));
    }
}
