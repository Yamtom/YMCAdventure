package me.yamtom.ymcadventure.hooks;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

/**
 * Безпечний reflection-хук для CoreProtect API (перевірка історії змін блоків на будмайданчиках).
 */
public final class CoreProtectHook {

    private final boolean enabled;
    private final Logger logger;
    private Object api;

    public CoreProtectHook(boolean enabled, Logger logger) {
        this.logger = logger;
        Plugin cp = enabled ? Bukkit.getPluginManager().getPlugin("CoreProtect") : null;
        if (cp != null && cp.isEnabled()) {
            Object resolved = null;
            try {
                Method getApi = cp.getClass().getMethod("getAPI");
                Object candidate = getApi.invoke(cp);
                if (candidate != null) {
                    Method isEnabled = candidate.getClass().getMethod("isEnabled");
                    if (Boolean.TRUE.equals(isEnabled.invoke(candidate))) {
                        resolved = candidate;
                    }
                }
            } catch (Throwable t) {
                logger.log(Level.FINE, "[CoreProtectHook] CoreProtect API недоступний: " + t.getMessage());
            }
            this.api = resolved;
            this.enabled = resolved != null;
        } else {
            this.enabled = false;
        }
    }

    public boolean isAvailable() {
        return enabled;
    }

    /** Чи є в історії блока дія справжнього гравця (системні записи на кшталт {@code #water} не враховуються). */
    public boolean hasPlayerEdit(Block block, int lookbackSeconds) {
        if (!enabled || api == null || block == null) return false;
        try {
            Method lookup = api.getClass().getMethod("blockLookup", Block.class, int.class);
            @SuppressWarnings("unchecked")
            List<String[]> rows = (List<String[]>) lookup.invoke(api, block, lookbackSeconds);
            // Рядок API: [0] час, [1] автор, ...
            return rows != null && rows.stream().anyMatch(r -> r.length > 1 && !r[1].startsWith("#"));
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Одноразова перевірка історії змін блоків гравцями у радіусі навколо {@code center}.
     * Безпечніше викликати в асинхронному потоці, щоб не блокувати головний тік DuckDB-запитом.
     */
    @SuppressWarnings("unchecked")
    public Optional<String> findPlayerEditInRadius(Location center, int radius, int lookbackSeconds) {
        if (!enabled || api == null || center == null) return Optional.empty();
        List<String[]> rows = null;
        try {
            Method partial = api.getClass().getMethod(
                    "performPartialLookup",
                    int.class, List.class, List.class, List.class, List.class, List.class,
                    int.class, Location.class, int.class, int.class
            );
            rows = (List<String[]>) partial.invoke(
                    api, lookbackSeconds, null, null, null, null, List.of(0, 1),
                    radius, center, 0, 50
            );
        } catch (NoSuchMethodException fallbackEx) {
            try {
                Method full = api.getClass().getMethod(
                        "performLookup",
                        int.class, List.class, List.class, List.class, List.class, List.class,
                        int.class, Location.class
                );
                rows = (List<String[]>) full.invoke(
                        api, lookbackSeconds, null, null, null, null, List.of(0, 1),
                        radius, center
                );
            } catch (Throwable t) {
                logger.log(Level.FINE, "[CoreProtectHook] Не вдалося виконати радіусний lookup: " + t.getMessage());
                return Optional.empty();
            }
        } catch (Throwable t) {
            logger.log(Level.FINE, "[CoreProtectHook] Помилка радіусного lookup: " + t.getMessage());
            return Optional.empty();
        }
        if (rows == null) return Optional.empty();
        for (String[] r : rows) {
            if (r != null && r.length > 1 && r[1] != null && !r[1].isBlank() && !r[1].startsWith("#")) {
                return Optional.of("історія CoreProtect (гравець " + r[1] + ") у радіусі " + radius
                        + " бл. від " + center.getBlockX() + ", " + center.getBlockZ());
            }
        }
        return Optional.empty();
    }
}
