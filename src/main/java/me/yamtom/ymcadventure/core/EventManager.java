package me.yamtom.ymcadventure.core;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Центральний координатор зареєстрованих сабмодів подій.
 */
public final class EventManager {

    private final PersistenceManager persistence;
    private final Logger logger;
    private final Map<String, EventModule> modules = new LinkedHashMap<>();
    private final Map<String, EventScheduler> schedulers = new LinkedHashMap<>();
    private Clock clock;

    public EventManager(PersistenceManager persistence, Logger logger, Clock clock) {
        this.persistence = persistence;
        this.logger = logger;
        this.clock = clock;
    }

    public void register(EventModule module) {
        modules.put(module.id(), module);
        schedulers.put(module.id(), new EventScheduler(module.config(), clock));
        module.onRegister();
        tickModule(module.id());
    }

    public Collection<EventModule> modules() {
        return Collections.unmodifiableCollection(modules.values());
    }

    public Optional<EventModule> getModule(String id) {
        return Optional.ofNullable(modules.get(id));
    }

    public Optional<EventScheduler> getScheduler(String id) {
        return Optional.ofNullable(schedulers.get(id));
    }

    public void tickAll() {
        for (String id : modules.keySet()) {
            tickModule(id);
        }
    }

    /** Після перезавантаження YAML: таймер тримає копію конфігурації, тож нові дати він бачить лише так. */
    public void refreshSchedule(String id) {
        EventModule module = modules.get(id);
        if (module == null) return;
        schedulers.put(id, new EventScheduler(module.config(), clock));
        tickModule(id);
    }

    public EventLifecycleState tickModule(String id) {
        EventModule module = modules.get(id);
        EventScheduler scheduler = schedulers.get(id);
        if (module == null || scheduler == null) {
            return EventLifecycleState.PAUSED;
        }
        Instant now = scheduler.now();
        PersistenceManager.EventStateRecord state = persistence.loadEventState(id).orElseGet(() -> {
            PersistenceManager.EventStateRecord fresh = new PersistenceManager.EventStateRecord(
                    id,
                    EventLifecycleState.SCHEDULED,
                    "remnants_of_the_past",
                    now.getEpochSecond(),
                    false,
                    "AUTO",
                    "{}",
                    now.getEpochSecond()
            );
            persistence.saveEventState(fresh);
            return fresh;
        });

        EventLifecycleState target = scheduler.evaluateState(state.overrideMode(), state.epilogueFired());
        EventLifecycleState previous = state.lifecycleState();

        if (previous != target) {
            logger.info("[AdventureEvents] Подія '" + id + "' переходить: " + previous + " -> " + target);
            boolean epilogueFired = state.epilogueFired();
            if (target == EventLifecycleState.ACTIVE
                    && (previous == EventLifecycleState.SCHEDULED || previous == EventLifecycleState.PAUSED)) {
                module.onActivate(now);
            } else if (target == EventLifecycleState.EPILOGUE) {
                if (previous == EventLifecycleState.SCHEDULED) {
                    module.onActivate(now);
                }
                module.onEpilogueEnter(now);
                epilogueFired = true;
                target = EventLifecycleState.PERSISTENT;
            }
            PersistenceManager.EventStateRecord latest = persistence.loadEventState(id).orElse(state);
            PersistenceManager.EventStateRecord updated = new PersistenceManager.EventStateRecord(
                    latest.eventId(),
                    target,
                    latest.currentPhaseId(),
                    latest.phaseStartedUtc(),
                    epilogueFired || latest.epilogueFired(),
                    latest.overrideMode(),
                    latest.lockedScalingJson(),
                    now.getEpochSecond()
            );
            persistence.saveEventState(updated);
        }

        if (target == EventLifecycleState.ACTIVE || target == EventLifecycleState.PERSISTENT) {
            module.onTick(now);
        }
        return target;
    }

    public void setOverrideMode(String id, String mode) {
        EventScheduler scheduler = schedulers.get(id);
        Instant now = scheduler != null ? scheduler.now() : clock.instant();
        PersistenceManager.EventStateRecord cur = persistence.loadEventState(id).orElse(
                new PersistenceManager.EventStateRecord(
                        id, EventLifecycleState.SCHEDULED, "remnants_of_the_past",
                        now.getEpochSecond(), false, mode, "{}", now.getEpochSecond())
        );
        persistence.saveEventState(new PersistenceManager.EventStateRecord(
                cur.eventId(), cur.lifecycleState(), cur.currentPhaseId(), cur.phaseStartedUtc(),
                cur.epilogueFired(), mode, cur.lockedScalingJson(), now.getEpochSecond()
        ));
        tickModule(id);
    }

    public void shutdownAll() {
        for (EventModule m : modules.values()) {
            m.onShutdown();
        }
    }
}
