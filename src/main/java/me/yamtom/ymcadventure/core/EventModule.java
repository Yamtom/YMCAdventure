package me.yamtom.ymcadventure.core;

import java.time.Instant;

/**
 * Інтерфейс підключаємого сабмоду події (наприклад, {@code first_settlement}).
 */
public interface EventModule {

    String id();

    String displayName();

    EventConfig config();

    void onRegister();

    void onActivate(Instant now);

    void onPhaseEnter(PhaseDef phase, Instant now);

    void onTick(Instant now);

    void onEpilogueEnter(Instant now);

    void onShutdown();
}
