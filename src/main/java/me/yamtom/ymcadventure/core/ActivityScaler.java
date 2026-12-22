package me.yamtom.ymcadventure.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Адаптивне масштабування ресурсних квот під кількість активних гравців:
 * {@code R = max(1, round(R_base * (P / 4)^0.65))}.
 * Квоти фіксуються на початку кожного етапу (за аналогією з frozen objectives у MCA: Quests).
 */
public final class ActivityScaler {

    private final int defaultPlayers;
    private final int minPlayers;
    private final int maxPlayers;
    private final double exponent;
    private final Map<String, Integer> baseResources;

    public ActivityScaler(EventConfig config) {
        this(
                config.defaultActivePlayers(),
                config.minPlayers(),
                config.maxPlayers(),
                config.scalingExponent(),
                config.baseResources()
        );
    }

    public ActivityScaler(
            int defaultPlayers,
            int minPlayers,
            int maxPlayers,
            double exponent,
            Map<String, Integer> baseResources
    ) {
        this.defaultPlayers = defaultPlayers;
        this.minPlayers = minPlayers;
        this.maxPlayers = maxPlayers;
        this.exponent = exponent;
        this.baseResources = Map.copyOf(baseResources);
    }

    public int resolvePlayerCount(int observedActivePlayers) {
        if (observedActivePlayers == 0) {
            return defaultPlayers;
        }
        return Math.max(minPlayers, Math.min(maxPlayers, observedActivePlayers));
    }

    public double multiplier(int observedActivePlayers) {
        int p = resolvePlayerCount(observedActivePlayers);
        return Math.pow(p / 4.0, exponent);
    }

    public Map<String, Integer> scaleTotal(int observedActivePlayers) {
        double mult = multiplier(observedActivePlayers);
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : baseResources.entrySet()) {
            result.put(entry.getKey(), Math.max(1, (int) Math.round(entry.getValue() * mult)));
        }
        return result;
    }

    /**
     * Обчислює й фіксує ресурсну квоту для конкретного етапу.
     */
    public Map<String, Integer> scaleForPhase(int observedActivePlayers, PhaseDef phase) {
        double mult = multiplier(observedActivePlayers);
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : phase.resourceWeights().entrySet()) {
            double weight = entry.getValue();
            if (weight <= 0.0) {
                continue;
            }
            int base = baseResources.getOrDefault(entry.getKey(), 0);
            if (base <= 0) {
                continue;
            }
            int scaled = (int) Math.round(base * weight * mult);
            result.put(entry.getKey(), Math.max(1, scaled));
        }
        return result;
    }

    public Map<String, Integer> baseResources() {
        return baseResources;
    }
}
