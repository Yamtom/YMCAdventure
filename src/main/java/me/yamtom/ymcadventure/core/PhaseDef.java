package me.yamtom.ymcadventure.core;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Опис однієї стадії (фази) івенту з {@code phases.yml}.
 */
public record PhaseDef(
        String id,
        int order,
        String title,
        String titleUk,
        LocalDate startDate,
        LocalDate endDate,
        int progressTarget,
        boolean requireDiscovery,
        List<String> unlockedNpcs,
        List<String> unlockedProjects,
        Map<String, Double> resourceWeights
) {
    public PhaseDef {
        unlockedNpcs = unlockedNpcs == null ? List.of() : List.copyOf(unlockedNpcs);
        unlockedProjects = unlockedProjects == null ? List.of() : List.copyOf(unlockedProjects);
        resourceWeights = resourceWeights == null ? Map.of() : Collections.unmodifiableMap(resourceWeights);
    }

    public boolean isEpilogue() {
        return "epilogue".equals(id);
    }
}
