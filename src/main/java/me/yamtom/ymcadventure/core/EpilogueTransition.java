package me.yamtom.ymcadventure.core;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Допоміжна логіка плавного переходу після 3 лютого:
 * поєднує фіксовану дату заснування поселення з тихим фоновим добудовуванням
 * незавершених споруд, щоб у гравців лишався слід участі й не було відчуття «незакритого гештальту».
 */
public final class EpilogueTransition {

    /** Ключі в {@code settlement.phase_progress_json} (без зміни DDL SQLite). */
    public static final String KEY_FULLY_RESTORED = "epilogue:fully_restored";
    public static final String KEY_LAST_SELF_BUILD_H = "epilogue:last_self_build_h";

    /** Ключі одноразових сповіщень у {@code player_activity.rewards_claimed_json}. */
    public static final String NOTICE_EPILOGUE = "notice:epilogue";
    public static final String NOTICE_RESTORED = "notice:restored";

    private EpilogueTransition() {}

    /** @return {@code true}, якщо всі споруди плану вже досягли фінальної стадії. */
    public static boolean isFullyRestored(
            List<PersistenceManager.ConstructionRecord> constructions,
            int maxStageIndex
    ) {
        if (constructions == null || constructions.isEmpty()) return false;
        for (PersistenceManager.ConstructionRecord rec : constructions) {
            if (rec.stageIndex() < maxStageIndex) return false;
        }
        return true;
    }

    /** Чи настав час поставити наступну фонову стадію (коли жодна споруда не будується зараз). */
    public static boolean shouldTriggerBackgroundStep(
            boolean enabled,
            int intervalHours,
            boolean hasActiveBuild,
            boolean hasUnfinishedIdle,
            long lastSelfBuildHour,
            long nowEpochSeconds
    ) {
        if (!enabled || hasActiveBuild || !hasUnfinishedIdle) return false;
        long nowHour = nowEpochSeconds / 3600L;
        return (nowHour - lastSelfBuildHour) >= Math.max(1, intervalHours);
    }

    /**
     * Обирає наступну незавершену {@code IDLE}-споруду для фонової добудови.
     * Пріоритет мають уже початі споруди ({@code stageIndex > 0}, щоб спершу прибрати риштування),
     * далі — порядок {@code planOrder}.
     */
    public static Optional<PersistenceManager.ConstructionRecord> pickNextBackgroundProject(
            List<PersistenceManager.ConstructionRecord> constructions,
            List<String> planOrder,
            int maxStageIndex
    ) {
        Map<String, Integer> orderMap = new HashMap<>();
        for (int i = 0; i < planOrder.size(); i++) {
            orderMap.put(planOrder.get(i), i);
        }
        return constructions.stream()
                .filter(c -> c.stageIndex() < maxStageIndex && "IDLE".equals(c.state()))
                .min(Comparator
                        .<PersistenceManager.ConstructionRecord>comparingInt(c -> c.stageIndex() > 0 ? 0 : 1)
                        .thenComparingInt(c -> orderMap.getOrDefault(c.projectId(), Integer.MAX_VALUE))
                        .thenComparing(PersistenceManager.ConstructionRecord::projectId));
    }
}
