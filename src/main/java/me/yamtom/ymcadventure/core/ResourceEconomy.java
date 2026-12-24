package me.yamtom.ymcadventure.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Ресурсна економіка події. Масштабована квота фази водночас є умовою переходу далі
 * та бюджетом на споруди, які ця фаза відкриває, тому виконаної квоти завжди вистачає на будівництво.
 */
public final class ResourceEconomy {

    /** Префікс накопичувальних лічильників доставок у {@code phase_progress_json}. */
    public static final String DELIVERED_PREFIX = "delivered:";

    private ResourceEconomy() {}

    /** Відкидає ресурси, які ще не приносить жоден доступний контракт (інакше квота нездійсненна). */
    public static Map<String, Integer> onlySourced(Map<String, Integer> quota, Set<String> sourced) {
        return quota.entrySet().stream()
                .filter(e -> sourced.contains(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    /** Вартість однієї стадії однієї споруди: квота фази, поділена на всі її стадії. */
    public static Map<String, Integer> stageCost(Map<String, Integer> phaseQuota, int projects, int stagesPerProject) {
        Map<String, Integer> cost = new LinkedHashMap<>();
        int parts = projects * stagesPerProject;
        if (parts <= 0) return cost;
        phaseQuota.forEach((k, v) -> {
            if (v / parts > 0) cost.put(k, v / parts);
        });
        return cost;
    }

    public static boolean canAfford(Map<String, Integer> storage, Map<String, Integer> cost) {
        return cost.entrySet().stream().allMatch(e -> storage.getOrDefault(e.getKey(), 0) >= e.getValue());
    }

    /** Міра нестачі словами замість чисел: відносно квоти поточної фази. */
    public static String amountWord(int left, int phaseQuota) {
        double share = phaseQuota > 0 ? (double) left / phaseQuota : 1.0;
        if (share > 0.66) return "ще багато";
        if (share > 0.33) return "ще близько половини";
        return "вже небагато";
    }

    /**
     * Чого ще бракує: сума квот усіх пройдених і поточної фаз мінус усе доставлене за подію
     * (надлишок із попередніх фаз зараховується далі).
     */
    public static Map<String, Integer> missing(List<Map<String, Integer>> quotas, Map<String, Integer> progress) {
        Map<String, Integer> required = new LinkedHashMap<>();
        quotas.forEach(q -> q.forEach((k, v) -> required.merge(k, v, Integer::sum)));
        Map<String, Integer> out = new LinkedHashMap<>();
        required.forEach((k, v) -> {
            int left = v - progress.getOrDefault(DELIVERED_PREFIX + k, 0);
            if (left > 0) out.put(k, left);
        });
        return out;
    }
}
