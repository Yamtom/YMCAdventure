package me.yamtom.ymcadventure.npcs;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.yaml.snakeyaml.Yaml;
import me.yamtom.ymcadventure.core.JsonMini;
import me.yamtom.ymcadventure.core.PersistenceManager;

/**
 * Дієгетичні діалоги NPC та текст старого листа/фрагментів щоденника з {@code dialogues.yml}.
 * Ніколи не показує гравцям числові рівні чи шкали прогресу!
 */
public final class DialogueManager {

    public record NpcProfile(
            String role,
            String displayName,
            String profession,
            String titleRole,
            String unlockedPhase,
            String buildingId,
            double offsetX,
            double offsetY,
            double offsetZ,
            Map<String, List<String>> lines
    ) {}

    public record LetterDef(String title, String author, List<String> pages) {}

    public record FragmentDef(String title, String text) {}

    private final Map<String, NpcProfile> profiles;
    private final LetterDef starterLetter;
    private final List<FragmentDef> fragments;

    public DialogueManager(Map<String, NpcProfile> profiles, LetterDef starterLetter, List<FragmentDef> fragments) {
        this.profiles = Collections.unmodifiableMap(profiles);
        this.starterLetter = starterLetter;
        this.fragments = List.copyOf(fragments);
    }

    @SuppressWarnings("unchecked")
    public static DialogueManager fromYaml(InputStream in) {
        Yaml yaml = new Yaml();
        Map<String, Object> root = yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        Map<String, NpcProfile> profiles = new LinkedHashMap<>();

        if (root.get("npcs") instanceof Map<?, ?> npcsRaw) {
            for (Map.Entry<?, ?> e : npcsRaw.entrySet()) {
                String role = e.getKey().toString();
                Map<String, Object> m = (Map<String, Object>) e.getValue();
                List<Number> off = (List<Number>) m.getOrDefault("offset", List.of(0, 1, 0));
                Map<String, List<String>> lineMap = new LinkedHashMap<>();
                if (m.get("lines") instanceof Map<?, ?> lm) {
                    for (Map.Entry<?, ?> le : lm.entrySet()) {
                        List<String> ls = ((List<?>) le.getValue()).stream().map(Object::toString).toList();
                        lineMap.put(le.getKey().toString(), ls);
                    }
                }
                profiles.put(role, new NpcProfile(
                        role,
                        m.getOrDefault("name", role).toString(),
                        m.getOrDefault("profession", "VILLAGER").toString(),
                        m.getOrDefault("title_role", "").toString(),
                        m.getOrDefault("unlocked_phase", "remnants_of_the_past").toString(),
                        m.getOrDefault("building", "well_plaza").toString(),
                        off.get(0).doubleValue(),
                        off.get(1).doubleValue(),
                        off.get(2).doubleValue(),
                        lineMap
                ));
            }
        }

        Map<String, Object> sl = (Map<String, Object>) root.getOrDefault("starter_letter", Map.of());
        LetterDef letter = new LetterDef(
                sl.getOrDefault("title", "Старий лист").toString(),
                sl.getOrDefault("author", "Мандрівник").toString(),
                sl.get("pages") instanceof List<?> pl ? pl.stream().map(Object::toString).toList() : List.of()
        );

        List<FragmentDef> frags = new ArrayList<>();
        if (root.get("fragments") instanceof List<?> fl) {
            for (Object o : fl) {
                Map<String, Object> fm = (Map<String, Object>) o;
                frags.add(new FragmentDef(fm.get("title").toString(), fm.get("text").toString()));
            }
        }
        return new DialogueManager(profiles, letter, frags);
    }

    public Map<String, NpcProfile> allProfiles() {
        return profiles;
    }

    public Optional<NpcProfile> profile(String role) {
        return Optional.ofNullable(profiles.get(role));
    }

    public LetterDef starterLetter() {
        return starterLetter;
    }

    public List<FragmentDef> fragments() {
        return fragments;
    }

    public String pickLine(String role, String currentPhaseId, PersistenceManager.SettlementRecord settlement, boolean hasActiveBuild) {
        NpcProfile prof = profiles.get(role);
        if (prof == null) return "Вітаю у нашому поселенні.";

        Map<String, Integer> storage = settlement == null ? Map.of() : JsonMini.readIntMap(settlement.storageJson());
        String key = "default";
        if (hasActiveBuild && prof.lines().containsKey("building_active")) {
            key = "building_active";
        } else if (prof.lines().containsKey(currentPhaseId)) {
            key = currentPhaseId;
        } else if ("quartermaster".equals(role)) {
            if (storage.getOrDefault("timber", 0) < 64) key = "need_timber";
            else if (storage.getOrDefault("food", 0) < 64) key = "need_food";
            else if (storage.getOrDefault("coal", 0) < 32 || storage.getOrDefault("wool", 0) < 16) key = "need_wool_coal";
            else key = "balanced";
        } else if ("carpenter".equals(role)) {
            if (storage.getOrDefault("stone", 0) < 128) key = "need_stone";
            else if (storage.getOrDefault("timber", 0) < 128) key = "need_timber";
        } else if ("farmer".equals(role)) {
            if (storage.getOrDefault("food", 0) < 128) key = "need_food";
        } else if ("blacksmith".equals(role)) {
            if (storage.getOrDefault("iron", 0) < 32) key = "need_iron";
        }

        List<String> pool = prof.lines().getOrDefault(key, prof.lines().getOrDefault("default", List.of("Вітаю!")));
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }
}
