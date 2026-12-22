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
        String rewardText
) {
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
