package me.yamtom.ymcadventure.core;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Утиліта для компактної серіалізації Map/List/Set у JSON (використовує Gson із Paper).
 */
public final class JsonMini {

    private static final Gson GSON = new Gson();
    private static final Type INT_MAP_TYPE = new TypeToken<LinkedHashMap<String, Integer>>() {}.getType();
    private static final Type STR_SET_TYPE = new TypeToken<LinkedHashSet<String>>() {}.getType();
    private static final Type STR_MAP_TYPE = new TypeToken<LinkedHashMap<String, String>>() {}.getType();

    private JsonMini() {}

    public static String toJson(Object obj) {
        return GSON.toJson(obj);
    }

    public static <T> T read(String json, Class<T> type) {
        return GSON.fromJson(json, type);
    }

    public static Map<String, Integer> readIntMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        Map<String, Integer> m = GSON.fromJson(json, INT_MAP_TYPE);
        return m == null ? new LinkedHashMap<>() : m;
    }

    public static Set<String> readStringSet(String json) {
        if (json == null || json.isBlank()) return new LinkedHashSet<>();
        Set<String> s = GSON.fromJson(json, STR_SET_TYPE);
        return s == null ? new LinkedHashSet<>() : s;
    }

    public static Map<String, String> readStringMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        Map<String, String> m = GSON.fromJson(json, STR_MAP_TYPE);
        return m == null ? new LinkedHashMap<>() : m;
    }

    public static List<String> readStringList(String json) {
        return new ArrayList<>(readStringSet(json));
    }
}
