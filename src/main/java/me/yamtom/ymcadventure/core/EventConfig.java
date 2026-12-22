package me.yamtom.ymcadventure.core;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Іммутабельна конфігурація івенту з {@code event.yml} (чистий SnakeYAML — зручно для JUnit-тестів).
 */
public record EventConfig(
        String id,
        String name,
        String displayName,
        String worldName,
        ZoneId timezone,
        Instant startInstant,
        Instant endInstant,
        boolean calendarGates,
        boolean carryUnfinishedProjects,
        int settlementRadius,
        int maxConcurrentProjects,
        boolean autonomousGrowth,
        int locateMinRadius,
        int locateMaxRadius,
        int borderSafetyMargin,
        int discoveryRadius,
        int checkIntervalTicks,
        double minimumPlayerDistance,
        boolean requireUntrackedChunks,
        int blocksPerTick,
        boolean preservePlayerBlocks,
        int retryDelaySeconds,
        int maxFailedAttempts,
        int ruinToPrepMinH,
        int ruinToPrepMaxH,
        int prepToBuildingMinH,
        int prepToBuildingMaxH,
        int buildingToCompleteMinH,
        int buildingToCompleteMaxH,
        int activeWindowDays,
        int defaultActivePlayers,
        int minPlayers,
        int maxPlayers,
        double scalingExponent,
        Map<String, Integer> baseResources,
        boolean rewardsPersonal,
        boolean rewardsCollective,
        int participationThreshold,
        boolean epilogueBackgroundSelfFinish,
        int epilogueSelfBuildIntervalHours
) {

    @SuppressWarnings("unchecked")
    public static EventConfig fromYaml(InputStream in) {
        Yaml yaml = new Yaml();
        Map<String, Object> root = yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        if (root == null) {
            throw new IllegalArgumentException("Порожній файл event.yml");
        }
        String id = str(root, "id", "first_settlement");
        String name = str(root, "name", "The First Settlement");
        String displayName = str(root, "display_name", name);
        String world = str(root, "world", "adventure");

        Map<String, Object> sched = map(root, "schedule");
        ZoneId zone = ZoneId.of(str(sched, "timezone", "Europe/Kyiv"));
        Instant start = LocalDateTime.parse(str(sched, "start", "2026-12-25T00:00:00")).atZone(zone).toInstant();
        Instant end = LocalDateTime.parse(str(sched, "end", "2027-02-03T00:00:00")).atZone(zone).toInstant();

        Map<String, Object> prog = map(root, "progression");
        boolean calGates = bool(prog, "calendar_gates", true);
        boolean carry = bool(prog, "carry_unfinished_projects", true);

        Map<String, Object> set = map(root, "settlement");
        int radius = num(set, "radius", 96);
        int maxConc = num(set, "max_concurrent_projects", 2);
        boolean autoGrowth = bool(set, "autonomous_growth", false);
        int locMin = num(set, "locate_min_radius", 180);
        int locMax = num(set, "locate_max_radius", 580);
        int margin = num(set, "border_safety_margin", 96);
        int discRad = num(set, "discovery_radius", 36);

        Map<String, Object> con = map(root, "construction");
        int checkTicks = num(con, "check_interval_ticks", 1200);
        double minDist = dbl(con, "minimum_player_distance", 128.0);
        boolean reqUntracked = bool(con, "require_untracked_chunks", true);
        int bpt = num(con, "blocks_per_tick", 64);
        boolean preserve = bool(con, "preserve_player_blocks", true);
        int retrySec = num(con, "retry_delay_seconds", 60);
        int maxFail = num(con, "max_failed_attempts", 3);

        Map<String, Object> delays = map(con, "delays_hours");
        Map<String, Object> d1 = map(delays, "ruin_to_prep");
        Map<String, Object> d2 = map(delays, "prep_to_building");
        Map<String, Object> d3 = map(delays, "building_to_complete");

        Map<String, Object> sc = map(root, "scaling");
        int winDays = num(sc, "active_window_days", 14);
        int defP = num(sc, "default_active_players", 4);
        int minP = num(sc, "min_players", 1);
        int maxP = num(sc, "max_players", 20);
        double exp = dbl(sc, "exponent", 0.65);
        Map<String, Object> brRaw = map(sc, "base_resources");
        Map<String, Integer> baseRes = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : brRaw.entrySet()) {
            baseRes.put(e.getKey(), ((Number) e.getValue()).intValue());
        }

        Map<String, Object> rew = map(root, "rewards");
        boolean rPers = bool(rew, "personal", true);
        boolean rColl = bool(rew, "collective", true);
        int pThresh = num(rew, "participation_threshold", 3);

        Map<String, Object> epi = map(root, "epilogue");
        boolean epiSelfFinish = bool(epi, "background_self_finish", true);
        int epiIntervalH = Math.max(1, num(epi, "self_build_interval_hours", 36));

        return new EventConfig(
                id, name, displayName, world, zone, start, end,
                calGates, carry,
                radius, maxConc, autoGrowth, locMin, locMax, margin, discRad,
                checkTicks, minDist, reqUntracked, bpt, preserve, retrySec, maxFail,
                num(d1, "min", 2), num(d1, "max", 6),
                num(d2, "min", 6), num(d2, "max", 12),
                num(d3, "min", 12), num(d3, "max", 24),
                winDays, defP, minP, maxP, exp, Collections.unmodifiableMap(baseRes),
                rPers, rColl, pThresh,
                epiSelfFinish, epiIntervalH
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> parent, String key) {
        Object o = parent.get(key);
        return (o instanceof Map<?, ?> m) ? (Map<String, Object>) m : Collections.emptyMap();
    }

    private static String str(Map<String, Object> m, String k, String def) {
        Object o = m.get(k);
        return o == null ? def : o.toString();
    }

    private static int num(Map<String, Object> m, String k, int def) {
        Object o = m.get(k);
        return (o instanceof Number n) ? n.intValue() : def;
    }

    private static double dbl(Map<String, Object> m, String k, double def) {
        Object o = m.get(k);
        return (o instanceof Number n) ? n.doubleValue() : def;
    }

    private static boolean bool(Map<String, Object> m, String k, boolean def) {
        Object o = m.get(k);
        return (o instanceof Boolean b) ? b : def;
    }
}
