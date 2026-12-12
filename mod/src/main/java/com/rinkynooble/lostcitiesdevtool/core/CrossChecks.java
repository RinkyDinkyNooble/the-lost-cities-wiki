package com.rinkynooble.lostcitiesdevtool.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Faults that only show across files: a multibuilding against the area it must fit
 * in, a multibuilding's chunks against its first chunk's floor count, a building's
 * palette against the style palettes of the cities it stands in.
 *
 * <p>Gson only. The input is every asset of each kind, raw, keyed by full id.
 * Each rule reads only what it can decide; a value it cannot read is skipped rather
 * than guessed, because a false alarm from a checker costs more than a miss.
 */
public final class CrossChecks {

    private CrossChecks() {
    }

    /** All assets: kind ("buildings", "multibuildings", ...) to id to JSON. */
    public record Assets(Map<String, Map<String, JsonObject>> byKind) {
        Map<String, JsonObject> of(String kind) {
            return byKind.getOrDefault(kind, Map.of());
        }
    }

    public static List<Finding> run(Assets a) {
        List<Finding> out = new ArrayList<>();
        areas(a, out);
        storeys(a, out);
        palettes(a, out);
        turnedParts(a, out);
        scattered(a, out);
        skinPalettes(a, out);
        return out;
    }

    private static boolean turns(JsonObject o) {
        return VariantKeys.rotations(o.get(VariantKeys.ROTATIONS), new ArrayList<>()).turns();
    }

    /** The buildings that turn: their own `rotations`, or a turning multibuilding's or scattered file's chunks. */
    public static Set<String> turning(Assets a) {
        Set<String> out = new TreeSet<>();
        a.of("buildings").forEach((id, b) -> {
            if (turns(b)) {
                out.add(id);
            }
        });
        for (JsonObject m : a.of("multibuildings").values()) {
            if (turns(m)) {
                out.addAll(chunks(m));
            }
        }
        Set<String> roadside = roadsideOnly(a);
        a.of("scattered").forEach((id, s) -> {
            if (turns(s) && !roadside.contains(id)) {
                String multi = Json.string(s, "multibuilding", null);
                if (multi == null) {
                    for (JsonElement b : Json.array(s, "buildings")) {
                        if (b.isJsonPrimitive()) {
                            out.add(qualify(b.getAsString()));
                        }
                    }
                } else if (a.of("multibuildings").containsKey(qualify(multi))) {
                    out.addAll(chunks(a.of("multibuildings").get(qualify(multi))));
                }
            }
        });
        return out;
    }

    /** The buildings on a multibuilding's chunks, each once, in the order its grid gives them. */
    private static Set<String> chunks(JsonObject multi) {
        Set<String> out = new LinkedHashSet<>();
        for (JsonElement row : Json.array(multi, "buildings")) {
            if (row.isJsonArray()) {
                for (JsonElement c : row.getAsJsonArray()) {
                    if (c.isJsonPrimitive()) {
                        out.add(qualify(c.getAsString()));
                    }
                }
            }
        }
        return out;
    }

    /**
     * The scattered files that world styles list, every time as {@code nearhighway}. That is
     * on the entry and not on the file, so one listed both ways is not among them.
     */
    static Set<String> roadsideOnly(Assets a) {
        Set<String> beside = new TreeSet<>();
        Set<String> away = new HashSet<>();
        for (JsonObject w : a.of("worldstyles").values()) {
            JsonObject settings = Json.object(w, "scattered");
            if (settings == null) {
                continue;
            }
            for (JsonElement e : Json.array(settings, "list")) {
                String name = e.isJsonObject() ? Json.string(e.getAsJsonObject(), "name", null) : null;
                if (name != null) {
                    (VariantKeys.bool(e.getAsJsonObject().get("nearhighway")) ? beside : away).add(qualify(name));
                }
            }
        }
        beside.removeAll(away);
        return beside;
    }

    // ------------------------------------------------------------------ 5. scattered files

    /** Keys on a scattered file that nothing will read. */
    static void scattered(Assets a, List<Finding> out) {
        Set<String> roadside = roadsideOnly(a);
        for (Map.Entry<String, JsonObject> s : a.of("scattered").entrySet()) {
            for (String key : VariantKeys.NOT_ON_SCATTERED) {
                if (s.getValue().has(key)) {
                    out.add(Finding.warn(file("scattered", s.getKey()), 0,
                            "`" + key + "` does nothing on a scattered file: the unit stands outside any city, "
                                    + "and is picked by its `weight` in the world style",
                            "Remove it. `rotations`, `skins` and `connections` are the keys read here"));
                }
            }
            // With `rotatable`, any turning key still has Lost Cities' turn to the road reach every block.
            if (turns(s.getValue()) && roadside.contains(s.getKey())
                    && !VariantKeys.bool(s.getValue().get("rotatable"))) {
                out.add(Finding.warn(file("scattered", s.getKey()), 0,
                        "`rotations` is ignored: every world style that lists this file has it `nearhighway`, "
                                + "and a unit beside a highway keeps facing the road",
                        "Remove it, or use Lost Cities' `rotatable` to let the unit stand on any side of a road"));
            }
        }
    }

    // ------------------------------------------------------------------ 6. skins' palettes

    /** A skin naming a palette no pack has, which is laid without it. */
    static void skinPalettes(Assets a, List<Finding> out) {
        for (String kind : List.of("buildings", "multibuildings", "parts", "scattered")) {
            for (Map.Entry<String, JsonObject> e : a.of(kind).entrySet()) {
                for (VariantKeys.Skin s : VariantKeys.skins(e.getValue().get(VariantKeys.SKINS), new ArrayList<>())) {
                    if (s.palette() != null && !a.of("palettes").containsKey(qualify(s.palette()))) {
                        out.add(Finding.warn(file(kind, e.getKey()), 0,
                                "skin `" + s.name() + "` names palette `" + s.palette() + "`, which no pack has, "
                                        + "so the skin is laid without it",
                                "Name a file in a pack's lostcities/palettes folder"));
                    }
                }
            }
        }
    }

    /** The parts a building lays, from `parts` and `parts2`. */
    public static Set<String> partsOf(JsonObject building) {
        Set<String> out = new LinkedHashSet<>();
        for (String key : new String[]{"parts", "parts2"}) {
            for (JsonElement e : Json.array(building, key)) {
                if (e.isJsonObject()) {
                    String p = Json.string(e.getAsJsonObject(), "part", null);
                    if (p != null) {
                        out.add(qualify(p));
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 4. turned parts

    /**
     * A part narrower than a chunk in a building that turns. A turn is about the
     * chunk's middle, so a 10 by 16 part at the west edge lands at the east edge
     * after a half turn, which is right for the building and rarely what a part
     * that size was drawn for.
     */
    static void turnedParts(Assets a, List<Finding> out) {
        Set<String> reported = new HashSet<>();
        for (String b : turning(a)) {
            JsonObject building = a.of("buildings").get(b);
            if (building == null) {
                continue;
            }
            for (String p : partsOf(building)) {
                JsonObject part = a.of("parts").get(p);
                if (part == null || !reported.add(p)) {
                    continue;
                }
                int x = Json.intOf(part, "xsize", 16);
                int z = Json.intOf(part, "zsize", 16);
                if (x != 16 || z != 16) {
                    out.add(Finding.warn(file("parts", p), 0,
                            "is " + x + " by " + z + " and " + b + " turns; a turn is about the chunk's middle, "
                                    + "so this part moves across the chunk as well as turning",
                            "Draw it 16 by 16, padding with air, if it must keep its place"));
                }
            }
        }
    }

    /** A Lost Cities name as an id: a name with no namespace is Lost Cities' own. */
    public static String qualify(String name) {
        return name.indexOf(':') >= 0 ? name : "lostcities:" + name;
    }

    /** The file an asset id is read from, as the asset check names files. */
    public static String file(String kind, String id) {
        int c = id.indexOf(':');
        return id.substring(0, c) + ":lostcities/" + kind + "/" + id.substring(c + 1) + ".json";
    }

    // ------------------------------------------------------------------ city style chains

    /** A city style's selector list of one kind, its inherited ones included. */
    static List<String> selected(Assets a, String cityStyle, String kind) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String at = cityStyle;
        while (at != null && seen.add(at)) {
            JsonObject cs = a.of("citystyles").get(at);
            if (cs == null) {
                break;
            }
            JsonObject sel = Json.object(cs, "selectors");
            if (sel != null) {
                JsonArray list = Json.array(sel, kind);
                if (list != null) {
                    for (JsonElement e : list) {
                        if (e.isJsonObject()) {
                            String v = Json.string(e.getAsJsonObject(), "value", null);
                            if (v != null) {
                                out.add(qualify(v));
                            }
                        }
                    }
                }
            }
            String inherit = Json.string(cs, "inherit", null);
            at = inherit == null ? null : qualify(inherit);
        }
        return out;
    }

    /** A city style's {@code style}, through its inheritance. */
    static String style(Assets a, String cityStyle) {
        Set<String> seen = new HashSet<>();
        String at = cityStyle;
        while (at != null && seen.add(at)) {
            JsonObject cs = a.of("citystyles").get(at);
            if (cs == null) {
                return null;
            }
            String s = Json.string(cs, "style", null);
            if (s != null) {
                return qualify(s);
            }
            String inherit = Json.string(cs, "inherit", null);
            at = inherit == null ? null : qualify(inherit);
        }
        return null;
    }

    // ------------------------------------------------------------------ 1. areas

    /**
     * A multibuilding wider or deeper than its world style's {@code areasize}.
     * Lost Cities draws a spot for it with {@code nextInt(areasize - dim + 1)},
     * which throws for a bound below one, in the middle of planning an area.
     */
    static void areas(Assets a, List<Finding> out) {
        for (Map.Entry<String, JsonObject> ws : a.of("worldstyles").entrySet()) {
            JsonObject multi = Json.object(ws.getValue(), "multisettings");
            int area = multi == null ? 10 : Json.intOf(multi, "areasize", 10);
            JsonArray styles = Json.array(ws.getValue(), "citystyles");
            if (styles == null) {
                continue;
            }
            Set<String> reported = new HashSet<>();
            for (JsonElement e : styles) {
                if (!e.isJsonObject()) {
                    continue;
                }
                String cs = Json.string(e.getAsJsonObject(), "citystyle", null);
                if (cs == null) {
                    continue;
                }
                for (String mb : selected(a, qualify(cs), "multibuildings")) {
                    JsonObject m = a.of("multibuildings").get(mb);
                    if (m == null || !reported.add(mb)) {
                        continue;
                    }
                    int dx = Json.intOf(m, "dimx", 0);
                    int dz = Json.intOf(m, "dimz", 0);
                    List<String> p = new ArrayList<>();
                    VariantKeys.Rotations r = VariantKeys.rotations(m.get(VariantKeys.ROTATIONS), p);
                    boolean quarter = r.weights()[1] > 0 || r.weights()[3] > 0;
                    int wide = quarter ? Math.max(dx, dz) : dx;
                    int deep = quarter ? Math.max(dx, dz) : dz;
                    if (wide > area || deep > area) {
                        out.add(Finding.error(file("multibuildings", mb), 0,
                                "is " + dx + " by " + dz + (quarter ? " (turned, up to " + wide + " by " + deep + ")" : "")
                                        + " chunks, larger than world style " + ws.getKey() + "'s areasize of " + area
                                        + "; Lost Cities throws while planning the area it is drawn in",
                                "Raise multisettings.areasize in " + ws.getKey() + " to at least "
                                        + Math.max(wide, deep) + ", or take it out of the city style"));
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 2. storeys

    /**
     * Every chunk of a multibuilding takes its first chunk's floor and cellar count.
     * Where that building fixes its count (min and max both set, and overridden or
     * equal), every other building of the grid needs a part for every level of
     * it, or the chunk fails with "No part condition matches".
     */
    static void storeys(Assets a, List<Finding> out) {
        for (Map.Entry<String, JsonObject> mb : a.of("multibuildings").entrySet()) {
            JsonArray grid = Json.array(mb.getValue(), "buildings");
            if (grid == null || grid.isEmpty() || !grid.get(0).isJsonArray()
                    || grid.get(0).getAsJsonArray().isEmpty()) {
                continue;
            }
            String anchorId;
            try {
                anchorId = qualify(grid.get(0).getAsJsonArray().get(0).getAsString());
            } catch (RuntimeException e) {
                continue;
            }
            JsonObject anchor = a.of("buildings").get(anchorId);
            if (anchor == null) {
                continue;
            }
            int[] floors = bounds(anchor, "minfloors", "maxfloors");
            int[] cellars = bounds(anchor, "mincellars", "maxcellars");
            if (floors == null) {
                continue;
            }
            if (cellars == null) {
                cellars = new int[]{0, 0};
            }
            for (String id : chunks(mb.getValue())) {
                JsonObject b = a.of("buildings").get(id);
                String gap = b == null || id.equals(anchorId) ? null : missing(b, floors, cellars);
                if (gap != null) {
                    out.add(Finding.error(file("multibuildings", mb.getKey()), 0,
                            "chunk building " + id + " has no part for " + gap + ", and every chunk takes "
                                    + anchorId + "'s " + range(floors) + " floors and " + range(cellars)
                                    + " cellars; that chunk fails with \"No part condition matches\"",
                            "Give " + id + " a part for every level of " + anchorId
                                    + "'s count, or make the first chunk a building with the same count"));
                }
            }
        }
    }

    private static String range(int[] r) {
        return r[0] == r[1] ? Integer.toString(r[0]) : r[0] + " to " + r[1];
    }

    /** A building's fixed bounds, or null where the profile can still move them. */
    static int[] bounds(JsonObject b, String min, String max) {
        int lo = Json.intOf(b, min, -1);
        int hi = Json.intOf(b, max, -1);
        boolean override = Json.bool(b, "overrideFloors", false);
        if (lo < 0 || hi < 0 || hi < lo) {
            return null;
        }
        if (!override && lo != hi) {
            return null;
        }
        return new int[]{lo, hi};
    }

    /** The first level of the range no part entry can match, or null. */
    static String missing(JsonObject b, int[] floors, int[] cellars) {
        JsonArray parts = Json.array(b, "parts");
        if (parts == null) {
            return null;
        }
        for (int f = floors[0]; f <= floors[1]; f++) {
            for (int c = cellars[0]; c <= cellars[1]; c++) {
                for (int level = -c; level <= f; level++) {
                    boolean any = false;
                    for (JsonElement e : parts) {
                        if (e.isJsonObject() && mayMatch(e.getAsJsonObject(), level, f)) {
                            any = true;
                            break;
                        }
                    }
                    if (!any) {
                        return "level " + level + " of a building " + f + " floors tall";
                    }
                }
            }
        }
        return null;
    }

    private static final Set<String> DECIDED = Set.of("part", "floor", "range", "top", "ground", "cellar");

    /** Whether a part entry can match a level, by the keys that need no world; any other key counts as maybe. */
    static boolean mayMatch(JsonObject entry, int level, int floors) {
        for (String k : entry.keySet()) {
            if (!DECIDED.contains(k)) {
                return true;
            }
        }
        if (entry.has("floor") && Json.intOf(entry, "floor", Integer.MIN_VALUE) != level) {
            return false;
        }
        if (entry.has("range")) {
            String r = Json.string(entry, "range", "");
            String[] two = r.split(",");
            try {
                int lo = Integer.parseInt(two[0].trim());
                int hi = Integer.parseInt(two[1].trim());
                if (level < lo || level > hi) {
                    return false;
                }
            } catch (RuntimeException e) {
                return true;
            }
        }
        if (entry.has("top") && Json.bool(entry, "top", false) != (level == floors)) {
            return false;
        }
        if (entry.has("ground") && Json.bool(entry, "ground", false) != (level == 0)) {
            return false;
        }
        if (entry.has("cellar") && Json.bool(entry, "cellar", false) != (level < 0)) {
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ 3. palettes

    /**
     * A building's own palette redefining a character the style palettes of its
     * city styles also give. Lost Cities lays the building's palette over the
     * style's for the whole chunk, so everything else it draws there with that
     * character, a railway or subway under the building, a corridor, comes out in
     * the building's block. Lost Cities' own buildings are not reported.
     */
    static void palettes(Assets a, List<Finding> out) {
        Map<String, Set<String>> stylesOfBuilding = new LinkedHashMap<>();
        for (String cs : a.of("citystyles").keySet()) {
            String style = style(a, cs);
            if (style == null) {
                continue;
            }
            for (String b : selected(a, cs, "buildings")) {
                stylesOfBuilding.computeIfAbsent(b, k -> new LinkedHashSet<>()).add(style);
            }
        }
        for (Map.Entry<String, Set<String>> e : stylesOfBuilding.entrySet()) {
            String id = e.getKey();
            if (id.startsWith("lostcities:")) {
                continue;
            }
            JsonObject b = a.of("buildings").get(id);
            if (b == null) {
                continue;
            }
            Set<Character> own = buildingChars(a, b);
            if (own.isEmpty()) {
                continue;
            }
            Set<Character> styleChars = new HashSet<>();
            for (String style : e.getValue()) {
                styleChars.addAll(styleChars(a, style));
            }
            Set<Character> both = new TreeSet<>(own);
            both.retainAll(styleChars);
            // The building's filler and rubble are meant to come from its own palette.
            if (both.isEmpty()) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (char c : both) {
                if (n++ == 12) {
                    sb.append(" ...");
                    break;
                }
                sb.append(n == 1 ? "" : " ").append('\'').append(c).append('\'');
            }
            out.add(Finding.warn(file("buildings", id), 0,
                    "its palette gives " + both.size() + " character" + (both.size() == 1 ? "" : "s")
                            + " the style palettes of its city styles also give (" + sb + "); in its chunk, "
                            + "everything else Lost Cities draws with them (railways, subways, corridors) "
                            + "takes this building's block",
                    "Use characters the style palettes leave free for the building's own blocks"));
        }
    }

    static Set<Character> buildingChars(Assets a, JsonObject b) {
        Set<Character> out = new HashSet<>();
        JsonObject inline = Json.object(b, "palette");
        if (inline != null) {
            chars(inline, out);
        }
        String ref = Json.string(b, "refpalette", null);
        if (ref != null) {
            JsonObject p = a.of("palettes").get(qualify(ref));
            if (p != null) {
                chars(p, out);
            }
        }
        return out;
    }

    static Set<Character> styleChars(Assets a, String style) {
        Set<Character> out = new HashSet<>();
        JsonObject s = a.of("styles").get(style);
        if (s == null) {
            return out;
        }
        JsonArray groups = Json.array(s, "randompalettes");
        if (groups == null) {
            return out;
        }
        for (JsonElement g : groups) {
            if (!g.isJsonArray()) {
                continue;
            }
            for (JsonElement e : g.getAsJsonArray()) {
                if (e.isJsonObject()) {
                    String name = Json.string(e.getAsJsonObject(), "palette", null);
                    JsonObject p = name == null ? null : a.of("palettes").get(qualify(name));
                    if (p != null) {
                        chars(p, out);
                    }
                }
            }
        }
        return out;
    }

    private static void chars(JsonObject palette, Set<Character> out) {
        JsonArray list = Json.array(palette, "palette");
        if (list == null) {
            return;
        }
        for (JsonElement e : list) {
            if (e.isJsonObject()) {
                String c = Json.string(e.getAsJsonObject(), "char", "");
                if (c.length() == 1) {
                    out.add(c.charAt(0));
                }
            }
        }
    }
}
