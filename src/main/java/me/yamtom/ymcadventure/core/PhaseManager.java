package me.yamtom.ymcadventure.core;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.yaml.snakeyaml.Yaml;

/**
 * Гібридна машина стадій: календарні вікна ({@code Europe/Kyiv}) відкривають доступ до етапів,
 * а фізичний перехід залежить від виконання умов та прогресу ({@code carry_unfinished_projects: true}).
 */
public final class PhaseManager {

    private final List<PhaseDef> phases;
    private final Map<String, PhaseDef> byId;
    private final ZoneId timezone;
    private final boolean calendarGates;

    public PhaseManager(List<PhaseDef> phases, ZoneId timezone, boolean calendarGates) {
        List<PhaseDef> sorted = new ArrayList<>(phases);
        sorted.sort(Comparator.comparingInt(PhaseDef::order));
        this.phases = List.copyOf(sorted);
        Map<String, PhaseDef> map = new LinkedHashMap<>();
        for (PhaseDef p : this.phases) {
            map.put(p.id(), p);
        }
        this.byId = Collections.unmodifiableMap(map);
        this.timezone = timezone;
        this.calendarGates = calendarGates;
    }

    @SuppressWarnings("unchecked")
    public static PhaseManager fromYaml(InputStream in, ZoneId timezone, boolean calendarGates) {
        Yaml yaml = new Yaml();
        Map<String, Object> root = yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        List<Map<String, Object>> raw = (List<Map<String, Object>>) root.get("phases");
        List<PhaseDef> list = new ArrayList<>();
        if (raw != null) {
            for (Map<String, Object> m : raw) {
                Map<String, Double> weights = new LinkedHashMap<>();
                Object rw = m.get("resource_weights");
                if (rw instanceof Map<?, ?> wMap) {
                    for (Map.Entry<?, ?> e : wMap.entrySet()) {
                        weights.put(e.getKey().toString(), ((Number) e.getValue()).doubleValue());
                    }
                }
                List<String> npcs = m.get("unlocked_npcs") instanceof List<?> nl
                        ? nl.stream().map(Object::toString).toList() : List.of();
                List<String> projs = m.get("unlocked_projects") instanceof List<?> pl
                        ? pl.stream().map(Object::toString).toList() : List.of();
                list.add(new PhaseDef(
                        m.get("id").toString(),
                        ((Number) m.get("order")).intValue(),
                        m.get("title").toString(),
                        m.getOrDefault("title_uk", m.get("title")).toString(),
                        LocalDate.parse(m.get("start_date").toString()),
                        LocalDate.parse(m.get("end_date").toString()),
                        ((Number) m.getOrDefault("progress_target", 0)).intValue(),
                        Boolean.TRUE.equals(m.get("require_discovery")),
                        npcs,
                        projs,
                        weights
                ));
            }
        }
        return new PhaseManager(list, timezone, calendarGates);
    }

    public List<PhaseDef> allPhases() {
        return phases;
    }

    public PhaseDef firstPhase() {
        return phases.getFirst();
    }

    public PhaseDef epiloguePhase() {
        return phases.stream().filter(PhaseDef::isEpilogue).findFirst().orElse(phases.getLast());
    }

    public Optional<PhaseDef> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public Optional<PhaseDef> nextPhase(String currentId) {
        PhaseDef cur = byId.get(currentId);
        if (cur == null) return Optional.empty();
        for (PhaseDef p : phases) {
            if (p.order() == cur.order() + 1) return Optional.of(p);
        }
        return Optional.empty();
    }

    /**
     * Перевіряє, чи відкрито календарне вікно етапу на момент {@code now}.
     */
    public boolean isCalendarOpen(PhaseDef phase, Instant now) {
        if (!calendarGates) return true;
        LocalDate today = now.atZone(timezone).toLocalDate();
        return !today.isBefore(phase.startDate());
    }

    /**
     * Визначає, чи можна перейти з {@code currentPhaseId} на наступний етап.
     * Незавершені проєкти переносяться далі, але перехід на наступний етап потребує
     * як відкриття календарного вікна, так і виконання мінімальних умов поточного етапу.
     */
    public Optional<PhaseDef> evaluateTransition(
            String currentPhaseId,
            Instant now,
            boolean discovered,
            Map<String, Integer> phaseProgress
    ) {
        PhaseDef cur = byId.get(currentPhaseId);
        if (cur == null || cur.isEpilogue()) {
            return Optional.empty();
        }
        Optional<PhaseDef> optNext = nextPhase(currentPhaseId);
        if (optNext.isEmpty()) {
            return Optional.empty();
        }
        PhaseDef next = optNext.get();
        if (next.isEpilogue()) {
            // Епілог запускається рівно по календарному закінченню події
            return isCalendarOpen(next, now) ? Optional.of(next) : Optional.empty();
        }
        if (!isCalendarOpen(next, now)) {
            return Optional.empty();
        }
        if (cur.requireDiscovery() && !discovered) {
            return Optional.empty();
        }
        int done = phaseProgress.getOrDefault(cur.id(), 0);
        if (done < cur.progressTarget()) {
            return Optional.empty();
        }
        return Optional.of(next);
    }

    /**
     * Обчислює інтегральний прихований прогрес поселення (0..100%).
     */
    public int computeIntegralProgressPercent(Map<String, Integer> phaseProgress) {
        int totalTarget = 0;
        int totalDone = 0;
        for (PhaseDef p : phases) {
            if (p.progressTarget() <= 0) continue;
            totalTarget += p.progressTarget();
            totalDone += Math.min(p.progressTarget(), Math.max(0, phaseProgress.getOrDefault(p.id(), 0)));
        }
        if (totalTarget == 0) return 0;
        return (int) Math.round((totalDone * 100.0) / totalTarget);
    }

    public boolean isPhaseUnlocked(String currentPhaseId, String targetPhaseId) {
        PhaseDef cur = byId.get(currentPhaseId);
        PhaseDef tgt = byId.get(targetPhaseId);
        if (cur == null || tgt == null) return false;
        return cur.order() >= tgt.order();
    }
}
