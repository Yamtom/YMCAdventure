package me.yamtom.ymcadventure.contracts;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.yaml.snakeyaml.Yaml;
import me.yamtom.ymcadventure.core.PhaseManager;

/**
 * Завантажує та фільтрує контракти й сюжетні мініквести з {@code contracts.yml}.
 */
public final class ContractManager {

    private final List<ContractDef> contracts;
    private final List<ContractDef> storyQuests;
    private final Map<String, ContractDef> byId;

    public ContractManager(List<ContractDef> contracts, List<ContractDef> storyQuests) {
        this.contracts = List.copyOf(contracts);
        this.storyQuests = List.copyOf(storyQuests);
        Map<String, ContractDef> m = new LinkedHashMap<>();
        for (ContractDef c : contracts) m.put(c.id(), c);
        for (ContractDef s : storyQuests) m.put(s.id(), s);
        this.byId = Collections.unmodifiableMap(m);
    }

    @SuppressWarnings("unchecked")
    public static ContractManager fromYaml(InputStream in) {
        Yaml yaml = new Yaml();
        Map<String, Object> root = yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        List<ContractDef> contracts = new ArrayList<>();
        List<ContractDef> quests = new ArrayList<>();

        if (root.get("contracts") instanceof List<?> cl) {
            for (Object obj : cl) {
                contracts.add(parseEntry((Map<String, Object>) obj));
            }
        }
        if (root.get("story_quests") instanceof List<?> ql) {
            for (Object obj : ql) {
                quests.add(parseEntry((Map<String, Object>) obj));
            }
        }
        return new ContractManager(contracts, quests);
    }

    @SuppressWarnings("unchecked")
    private static ContractDef parseEntry(Map<String, Object> m) {
        List<ContractDef.Requirement> reqs = new ArrayList<>();
        if (m.get("requirements") instanceof List<?> rl) {
            for (Object o : rl) {
                Map<String, Object> rm = (Map<String, Object>) o;
                String mat = rm.get("material") != null ? rm.get("material").toString() : null;
                String tag = rm.get("material_tag") != null ? rm.get("material_tag").toString() : null;
                int amt = rm.get("amount") instanceof Number n ? n.intValue() : 0;
                int hunt = rm.get("hunt_hostiles") instanceof Number n ? n.intValue() : 0;
                reqs.add(new ContractDef.Requirement(mat, tag, amt, hunt));
            }
        }
        List<ContractDef.RewardItem> rews = new ArrayList<>();
        if (m.get("reward") instanceof List<?> rw) {
            for (Object o : rw) {
                Map<String, Object> rm = (Map<String, Object>) o;
                rews.add(new ContractDef.RewardItem(
                        rm.get("material").toString(),
                        ((Number) rm.getOrDefault("amount", 1)).intValue()
                ));
            }
        }
        Map<String, Integer> storage = new LinkedHashMap<>();
        Map<String, Integer> progress = new LinkedHashMap<>();
        if (m.get("settlement_effect") instanceof Map<?, ?> eff) {
            if (eff.get("storage") instanceof Map<?, ?> sm) {
                for (Map.Entry<?, ?> e : sm.entrySet()) {
                    storage.put(e.getKey().toString(), ((Number) e.getValue()).intValue());
                }
            }
            if (eff.get("progress") instanceof Map<?, ?> pm) {
                for (Map.Entry<?, ?> e : pm.entrySet()) {
                    progress.put(e.getKey().toString(), ((Number) e.getValue()).intValue());
                }
            }
        }
        if (m.get("progress_grant") instanceof Map<?, ?> pg) {
            for (Map.Entry<?, ?> e : pg.entrySet()) {
                progress.put(e.getKey().toString(), ((Number) e.getValue()).intValue());
            }
        }
        return new ContractDef(
                m.get("id").toString(),
                m.get("title").toString(),
                m.getOrDefault("title_uk", m.get("title")).toString(),
                m.getOrDefault("category", "RESTORATION").toString(),
                m.get("phase").toString(),
                m.getOrDefault("npc", "pioneer").toString(),
                m.getOrDefault("type", "SUPPLY").toString(),
                m.getOrDefault("description", "").toString(),
                List.copyOf(reqs),
                List.copyOf(rews),
                Collections.unmodifiableMap(storage),
                Collections.unmodifiableMap(progress),
                Boolean.TRUE.equals(m.get("repeatable")),
                m.get("cooldown_hours") instanceof Number ch ? ch.intValue() : 0,
                m.get("goal") instanceof Number g ? g.intValue() : 1,
                m.get("reward_text") != null ? m.get("reward_text").toString() : "",
                parseSite(m.get("site")),
                m.get("mobs") instanceof List<?> ml ? ml.stream().map(Object::toString).toList() : List.of(),
                Boolean.TRUE.equals(m.get("night_only"))
        );
    }

    private static ContractDef.Site parseSite(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) return null;
        return new ContractDef.Site(
                ((Number) m.get("distance")).intValue(),
                ((Number) m.get("bearing")).intValue(),
                m.get("radius") instanceof Number r ? r.intValue() : 24,
                m.get("artifact").toString(),
                m.get("story").toString()
        );
    }

    public List<ContractDef> allContracts() {
        return contracts;
    }

    public List<ContractDef> allStoryQuests() {
        return storyQuests;
    }

    /** Ресурси, які приносить хоча б один контракт, відкритий до вказаної фази. */
    public Set<String> storageSources(PhaseManager pm, String phaseId) {
        return contracts.stream()
                .filter(c -> pm.isPhaseUnlocked(phaseId, c.phase()))
                .flatMap(c -> c.storageEffects().keySet().stream())
                .collect(Collectors.toSet());
    }

    public Optional<ContractDef> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public List<ContractDef> availableForPhase(PhaseManager pm, String currentPhaseId, String npcFilter) {
        List<ContractDef> out = new ArrayList<>();
        for (ContractDef c : contracts) {
            if (!pm.isPhaseUnlocked(currentPhaseId, c.phase())) continue;
            if (npcFilter != null && !npcFilter.isBlank() && !c.npc().equalsIgnoreCase(npcFilter)) continue;
            out.add(c);
        }
        for (ContractDef q : storyQuests) {
            if (!"ITEM_TURNIN".equals(q.type())) continue;
            if (!pm.isPhaseUnlocked(currentPhaseId, q.phase())) continue;
            if (npcFilter != null && !npcFilter.isBlank() && !q.npc().equalsIgnoreCase(npcFilter)) continue;
            out.add(q);
        }
        return out;
    }

    /**
     * Впорядковує контракти на дошці за пріоритетом:
     * 0 — дають дефіцитний ресурс поточного етапу (спершу контракти поточної фази);
     * 1 — контракти/пригоди поточної фази;
     * 2 — давніші контракти постачання/відновлення;
     * 3 — давніші пригоди (полювання/експедиції).
     */
    public static List<ContractDef> sortForBoard(
            List<ContractDef> list,
            PhaseManager pm,
            String currentPhaseId,
            Set<String> missingResources
    ) {
        Set<String> needed = missingResources == null ? Set.of() : missingResources;
        List<ContractDef> sorted = new ArrayList<>(list);
        sorted.sort(java.util.Comparator
                .comparingInt((ContractDef c) -> boardPriority(c, currentPhaseId, needed))
                .thenComparing((ContractDef c) -> !c.phase().equals(currentPhaseId))
                .thenComparingInt(c -> -pm.byId(c.phase()).map(me.yamtom.ymcadventure.core.PhaseDef::order).orElse(0)));
        return sorted;
    }

    private static int boardPriority(ContractDef c, String currentPhaseId, Set<String> needed) {
        boolean suppliesNeeded = !needed.isEmpty()
                && c.storageEffects().keySet().stream().anyMatch(needed::contains);
        if (suppliesNeeded) return 0;
        if (c.phase().equals(currentPhaseId)) return 1;
        return "ADVENTURE".equals(c.category()) ? 3 : 2;
    }
}
