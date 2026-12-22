package me.yamtom.ymcadventure.contracts;

import java.util.List;
import java.util.Map;

/**
 * Опис контракту або сюжетного мініквесту з {@code contracts.yml}.
 */
public record ContractDef(
        String id,
        String title,
        String titleUk,
        String category,     // RESTORATION | SUPPLY | ADVENTURE
        String phase,        // ID фази з phases.yml
        String npc,          // pioneer | quartermaster | carpenter | farmer | blacksmith | steward
        String type,         // SUPPLY | HUNT | DISCOVERY | FRAGMENTS | ITEM_TURNIN
        String description,
        List<Requirement> requirements,
        List<RewardItem> rewards,
        Map<String, Integer> storageEffects,
        Map<String, Integer> progressEffects,
        boolean repeatable,
        int cooldownHours,
        int goal,
        String rewardText,
        Site site,          // лише для EXPEDITION
        List<String> mobs,  // HUNT: порожньо = будь-які ворожі
        boolean nightOnly   // HUNT: зараховувати тільки вночі
) {
    /** Ціль експедиції: відстань і азимут від центру поселення. */
    public record Site(int distance, int bearing, int radius, String artifact, String story) {
        private static final int BORDER_MARGIN = 32;

        /** @return {@code {x, z}}, притиснуті всередину світового кордону з центром у (0, 0) */
        public int[] target(int centerX, int centerZ, double borderSize) {
            double rad = Math.toRadians(bearing);
            int limit = (int) Math.max(0, borderSize / 2 - BORDER_MARGIN);
            // Азимут як на компасі: 0 = північ (-Z), 90 = схід (+X)
            int x = centerX + (int) Math.round(Math.sin(rad) * distance);
            int z = centerZ - (int) Math.round(Math.cos(rad) * distance);
            return new int[]{Math.max(-limit, Math.min(limit, x)), Math.max(-limit, Math.min(limit, z))};
        }
    }

    public int huntGoal() {
        return requirements.stream().mapToInt(Requirement::huntHostiles).sum();
    }

    public boolean countsKill(String mobKey, boolean night) {
        return (mobs.isEmpty() || mobs.contains(mobKey)) && (!nightOnly || night);
    }

    public record Requirement(String material, String materialTag, int amount, int huntHostiles) {
        public boolean isTag() {
            return materialTag != null && !materialTag.isBlank();
        }
        public boolean isHunt() {
            return huntHostiles > 0;
        }
    }

    public record RewardItem(String material, int amount) {}

    public boolean isStoryQuest() {
        return "DISCOVERY".equals(type) || "FRAGMENTS".equals(type) || "ITEM_TURNIN".equals(type);
    }
}
