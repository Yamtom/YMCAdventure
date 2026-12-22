package me.yamtom.ymcadventure.core;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EventManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void preservesStateWrittenByOnActivateAndOnEpilogueEnter() throws IOException {
        EventConfig cfg;
        try (InputStream in = getClass().getResourceAsStream("/events/first_settlement/event.yml")) {
            assertNotNull(in);
            cfg = EventConfig.fromYaml(in);
        }

        PersistenceManager pm = new PersistenceManager(tempDir.resolve("em_test.db").toFile(), Logger.getLogger("test"));
        pm.open();
        try {
            // Заздалегідь записуємо стан SCHEDULED
            Instant beforeStart = cfg.startInstant().minusSeconds(60);
            Instant during = cfg.startInstant().plusSeconds(60);
            Instant afterEnd = cfg.endInstant().plusSeconds(60);

            EventManager em = new EventManager(pm, Logger.getLogger("test"), Clock.fixed(beforeStart, ZoneOffset.UTC));
            EventModule stub = new EventModule() {
                @Override public String id() { return cfg.id(); }
                @Override public String displayName() { return cfg.displayName(); }
                @Override public EventConfig config() { return cfg; }
                @Override public void onRegister() {}
                @Override public void onActivate(Instant now) {
                    pm.loadEventState(id()).ifPresent(cur -> pm.saveEventState(new PersistenceManager.EventStateRecord(
                            cur.eventId(), cur.lifecycleState(), cur.currentPhaseId(), now.getEpochSecond(),
                            cur.epilogueFired(), cur.overrideMode(), "{\"remnants_of_the_past\":{\"timber\":100}}", now.getEpochSecond()
                    )));
                }
                @Override public void onPhaseEnter(PhaseDef phase, Instant now) {}
                @Override public void onTick(Instant now) {}
                @Override public void onEpilogueEnter(Instant now) {
                    pm.loadEventState(id()).ifPresent(cur -> pm.saveEventState(new PersistenceManager.EventStateRecord(
                            cur.eventId(), cur.lifecycleState(), "epilogue", now.getEpochSecond(),
                            true, cur.overrideMode(), cur.lockedScalingJson(), now.getEpochSecond()
                    )));
                }
                @Override public void onShutdown() {}
            };

            em.register(stub);
            assertEquals(EventLifecycleState.SCHEDULED, pm.loadEventState(cfg.id()).orElseThrow().lifecycleState());

            // Перехід SCHEDULED -> ACTIVE через FORCE_ACTIVE не має затерти lockedScalingJson з onActivate
            em.setOverrideMode(cfg.id(), "FORCE_ACTIVE");
            PersistenceManager.EventStateRecord active = pm.loadEventState(cfg.id()).orElseThrow();
            assertEquals(EventLifecycleState.ACTIVE, active.lifecycleState());
            assertEquals("{\"remnants_of_the_past\":{\"timber\":100}}", active.lockedScalingJson());

            // Перехід ACTIVE -> EPILOGUE -> PERSISTENT не має затерти currentPhaseId="epilogue" з onEpilogueEnter
            em.getScheduler(cfg.id()).orElseThrow().setClock(Clock.fixed(afterEnd, ZoneOffset.UTC));
            EventLifecycleState endState = em.tickModule(cfg.id());
            assertEquals(EventLifecycleState.PERSISTENT, endState);
            PersistenceManager.EventStateRecord persisted = pm.loadEventState(cfg.id()).orElseThrow();
            assertEquals("epilogue", persisted.currentPhaseId());
            assertTrue(persisted.epilogueFired());
            assertEquals("{\"remnants_of_the_past\":{\"timber\":100}}", persisted.lockedScalingJson());

            // Перевірка переходу PAUSED -> ACTIVE через setOverrideMode
            em.getScheduler(cfg.id()).orElseThrow().setClock(Clock.fixed(during, ZoneOffset.UTC));
            pm.saveEventState(new PersistenceManager.EventStateRecord(
                    cfg.id(), EventLifecycleState.PAUSED, "remnants_of_the_past", during.getEpochSecond(),
                    false, "PAUSED", "{}", during.getEpochSecond()
            ));
            em.setOverrideMode(cfg.id(), "AUTO");
            PersistenceManager.EventStateRecord resumed = pm.loadEventState(cfg.id()).orElseThrow();
            assertEquals(EventLifecycleState.ACTIVE, resumed.lifecycleState());
            assertEquals("{\"remnants_of_the_past\":{\"timber\":100}}", resumed.lockedScalingJson());
        } finally {
            pm.close();
        }
    }
}
