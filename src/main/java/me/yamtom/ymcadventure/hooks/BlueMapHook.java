package me.yamtom.ymcadventure.hooks;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;

/**
 * Безпечний reflection-хук для інтеграції з BlueMap ({@code https://ymc.dynmap.me}).
 * Маркер з'являється <b>лише після</b> відкриття форпосту гравцями (без спойлерів).
 */
public final class BlueMapHook {

    private final boolean enabled;
    private final Logger logger;

    public BlueMapHook(boolean enabled, Logger logger) {
        this.enabled = enabled && Bukkit.getPluginManager().isPluginEnabled("BlueMap");
        this.logger = logger;
    }

    public boolean isAvailable() {
        return enabled;
    }

    public void updateSettlementMarker(String worldName, String label, int x, int y, int z, String detail) {
        if (!enabled) return;
        try {
            Class<?> apiClass = Class.forName("de.bluecolored.bluemap.api.BlueMapAPI");
            Method getInstance = apiClass.getMethod("getInstance");
            Optional<?> apiOpt = (Optional<?>) getInstance.invoke(null);
            if (apiOpt.isEmpty()) return;
            Object api = apiOpt.get();

            Method getWorld = apiClass.getMethod("getWorld", String.class);
            Optional<?> bmWorldOpt = (Optional<?>) getWorld.invoke(api, worldName);
            if (bmWorldOpt.isEmpty()) return;
            Object bmWorld = bmWorldOpt.get();

            Class<?> bmWorldClass = Class.forName("de.bluecolored.bluemap.api.BlueMapWorld");
            Method getMaps = bmWorldClass.getMethod("getMaps");
            Iterable<?> maps = (Iterable<?>) getMaps.invoke(bmWorld);

            Class<?> markerSetClass = Class.forName("de.bluecolored.bluemap.api.markers.MarkerSet");
            Method msBuilderMethod = markerSetClass.getMethod("builder");
            Object msBuilder = msBuilderMethod.invoke(null);
            msBuilder.getClass().getMethod("label", String.class).invoke(msBuilder, "Події YMC");
            Object markerSet = msBuilder.getClass().getMethod("build").invoke(msBuilder);

            Class<?> poiClass = Class.forName("de.bluecolored.bluemap.api.markers.POIMarker");
            Method poiBuilderMethod = poiClass.getMethod("builder");
            Object poiBuilder = poiBuilderMethod.invoke(null);
            poiBuilder.getClass().getMethod("label", String.class).invoke(poiBuilder, label);
            poiBuilder.getClass().getMethod("detail", String.class).invoke(poiBuilder, detail);

            Class<?> vecClass = Class.forName("com.flowpowered.math.vector.Vector3d");
            Constructor<?> vecCtor = vecClass.getConstructor(double.class, double.class, double.class);
            Object pos = vecCtor.newInstance((double) x, (double) y, (double) z);
            poiBuilder.getClass().getMethod("position", vecClass).invoke(poiBuilder, pos);
            Object marker = poiBuilder.getClass().getMethod("build").invoke(poiBuilder);

            Class<?> markerInterface = Class.forName("de.bluecolored.bluemap.api.markers.Marker");
            markerSetClass.getMethod("put", String.class, markerInterface)
                    .invoke(markerSet, "first_settlement_outpost", marker);

            for (Object mapObj : maps) {
                Method getMarkerSets = mapObj.getClass().getMethod("getMarkerSets");
                @SuppressWarnings("unchecked")
                java.util.Map<String, Object> sets = (java.util.Map<String, Object>) getMarkerSets.invoke(mapObj);
                sets.put("adventure_events", markerSet);
            }
            logger.info("[BlueMapHook] Оновлено маркер '" + label + "' на (" + x + ", " + y + ", " + z + ").");
        } catch (Throwable t) {
            logger.log(Level.FINE, "[BlueMapHook] Не вдалося оновити маркер BlueMap: " + t.getMessage());
        }
    }
}
