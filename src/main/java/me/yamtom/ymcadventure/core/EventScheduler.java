package me.yamtom.ymcadventure.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Автоматичний календарний таймер запуску/завершення сабмодів подій.
 * Працює за абсолютними мітками UTC (через {@link Clock}), тому стійкий до
 * {@code pause-when-empty-seconds=60}, перезапусків і лагів TPS.
 */
public final class EventScheduler {

    private static final DateTimeFormatter HUMAN_FMT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss", Locale.ROOT);

    private final EventConfig config;
    private Clock clock;

    public EventScheduler(EventConfig config, Clock clock) {
        this.config = config;
        this.clock = clock;
    }

    public EventScheduler(EventConfig config) {
        this(config, Clock.systemUTC());
    }

    public Instant now() {
        return clock.instant();
    }

    public void setClock(Clock clock) {
        this.clock = clock;
    }

    public EventLifecycleState evaluateState(String overrideMode, boolean epilogueAlreadyFired) {
        if ("PAUSED".equalsIgnoreCase(overrideMode)) {
            return EventLifecycleState.PAUSED;
        }
        Instant current = now();
        if ("FORCE_ACTIVE".equalsIgnoreCase(overrideMode)) {
            if (epilogueAlreadyFired) return EventLifecycleState.PERSISTENT;
            return !current.isBefore(config.endInstant())
                    ? EventLifecycleState.EPILOGUE
                    : EventLifecycleState.ACTIVE;
        }
        if (current.isBefore(config.startInstant())) {
            return EventLifecycleState.SCHEDULED;
        }
        if (current.isBefore(config.endInstant())) {
            return EventLifecycleState.ACTIVE;
        }
        return epilogueAlreadyFired ? EventLifecycleState.PERSISTENT : EventLifecycleState.EPILOGUE;
    }

    public Duration timeUntilStart() {
        Instant current = now();
        return current.isBefore(config.startInstant())
                ? Duration.between(current, config.startInstant())
                : Duration.ZERO;
    }

    public Duration timeUntilEnd() {
        Instant current = now();
        return current.isBefore(config.endInstant())
                ? Duration.between(current, config.endInstant())
                : Duration.ZERO;
    }

    public String formatInstantLocal(Instant instant) {
        return instant.atZone(config.timezone()).format(HUMAN_FMT) + " " + config.timezone().getId();
    }

    public static String formatDurationUk(Duration d) {
        long secs = Math.max(0, d.getSeconds());
        long days = secs / 86400;
        long hours = (secs % 86400) / 3600;
        long mins = (secs % 3600) / 60;
        long rem = secs % 60;
        if (days > 0) return days + " дн. " + hours + " год. " + mins + " хв.";
        if (hours > 0) return hours + " год. " + mins + " хв.";
        if (mins > 0) return mins + " хв. " + rem + " с.";
        return rem + " с.";
    }
}
