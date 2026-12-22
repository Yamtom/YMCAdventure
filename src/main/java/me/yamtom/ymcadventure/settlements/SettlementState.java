package me.yamtom.ymcadventure.settlements;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Генеральний план першого поселення (відносні зсуви 8 споруд від центральної точки).
 * Враховує компактний радіус {@code 96} блоків і затишне планування навколо криниці.
 */
public final class SettlementState {

    public static final String DEFAULT_SETTLEMENT_ID = "first_outpost";

    public record PlotDef(
            String id,
            String structureType,
            String displayUk,
            int dx,
            int dz,
            int rotation,
            boolean ruinOnStart,
            String requiredPhase
    ) {}

    public static final List<PlotDef> GENERAL_PLAN = List.of(
            new PlotDef("well_plaza",   "well_plaza",   "Криниця та площа",       -4,  -4, 0, true,  "reclamation"),
            new PlotDef("watchtower",   "watchtower",   "Сторожова вежа",        -18, -16, 0, true,  "reclamation"),
            new PlotDef("house_north",  "house_north",  "Північний будинок",     -15,   9, 0, true,  "reclamation"),
            new PlotDef("house_south",  "house_south",  "Південний будинок",       8,  10, 0, true,  "reclamation"),
            new PlotDef("warehouse",    "warehouse",    "Склад припасів",         10, -14, 0, true,  "first_hearth"),
            new PlotDef("blacksmith",   "blacksmith",   "Кузня",                  22,   0, 0, false, "place_to_call_home"),
            new PlotDef("farm_granary", "farm_granary", "Ферма та комора",       -28,   0, 0, false, "place_to_call_home"),
            new PlotDef("town_hall",    "town_hall",    "Ратуша та дошка",        -6, -24, 0, false, "foundation")
    );

    public static final Map<String, PlotDef> BY_ID;

    static {
        Map<String, PlotDef> m = new LinkedHashMap<>();
        for (PlotDef p : GENERAL_PLAN) {
            m.put(p.id(), p);
        }
        BY_ID = Map.copyOf(m);
    }

    private SettlementState() {}
}
