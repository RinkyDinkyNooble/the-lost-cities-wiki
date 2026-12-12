package com.rinkynooble.lostcitiesdevtool.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The DevTool's own keys on Lost Cities assets: rotations, skins, connections,
 * selection groups and city skin rules, read from the raw JSON.
 *
 * <p>Lost Cities' codecs ignore a key they have no field for, so a pack carrying
 * these loads unchanged without the DevTool, and generates as Lost Cities would.
 * Every key here is opt-in: absent, the asset behaves exactly as Lost Cities has it.
 *
 * <p>Gson only, no Minecraft type, so every rule here runs in a plain JVM
 * ({@code tools/VariantProbe.java}). A value of the wrong type is reported and
 * treated as absent rather than thrown, because this runs over hand-edited files.
 */
public final class VariantKeys {

    public static final String ROTATIONS = "rotations";
    public static final String SKINS = "skins";
    public static final String SKINMODE = "skinmode";
    public static final String CONNECTIONS = "connections";
    public static final String GROUP = "group";
    public static final String SELECTION = "selection";
    public static final String MULTISELECTION = "multiselection";
    public static final String SKINRULES = "skinrules";

    /** Every key this class reads, which is what makes a file worth reading here. */
    public static final Set<String> ALL = Set.of(ROTATIONS, SKINS, SKINMODE, CONNECTIONS,
            GROUP, SELECTION, MULTISELECTION, SKINRULES);

    /** The quarter turns, clockwise seen from above (Minecraft's CLOCKWISE_90: north to east). */
    public static final int[] DEGREES = {0, 90, 180, 270};

    private VariantKeys() {
    }

    public enum Connections {
        /** Lost Cities works connection and shape states out while it lays the part. */
        LOSTCITIES,
        /** The state written in the palette is placed as written. */
        KEEP,
        /** Connection and shape states are worked out again once the neighbours exist. */
        SETTLE;

        @Nullable
        static Connections parse(String s) {
            return switch (s.toLowerCase(Locale.ROOT)) {
                case "lostcities", "default" -> LOSTCITIES;
                case "keep" -> KEEP;
                case "settle" -> SETTLE;
                default -> null;
            };
        }
    }

    /**
     * Which quarter turns an instance may take, and their odds.
     *
     * @param weights indexed by quarter turn: 0, 90, 180, 270
     */
    public record Rotations(float[] weights) {
        public static final Rotations NONE = new Rotations(new float[]{1, 0, 0, 0});

        /** Whether any turn other than none can come out. */
        public boolean turns() {
            return weights[1] > 0 || weights[2] > 0 || weights[3] > 0;
        }

        /** The quarter turn (0 to 3) a roll in [0, 1) lands on. */
        public int pick(double u) {
            return pickWeighted(weights, u);
        }
    }

    /**
     * One alternate look.
     *
     * @param name     what ties a building's skin to its parts' skins of the same name
     * @param factor   odds against the other skins of the same list
     * @param palette  a palette laid over the level that declares the skin, or null
     * @param map      block to block, applied to the placed state: a key is a block id,
     *                 a block id with some properties ({@code id[half=top]}) or a tag
     *                 ({@code #ns:tag}); a value is a block id or a full state
     * @param keep     palette characters and block ids the map must not touch
     * @param commands whether the map also rewrites block states named in command blocks
     * @param fin      whether city skin rules are skipped for an instance wearing it
     */
    public record Skin(String name, float factor, @Nullable String palette,
                       Map<String, String> map, Set<String> keep, boolean commands,
                       boolean fin) {
        public boolean isBase() {
            return palette == null && map.isEmpty();
        }
    }

    /** What one building, multibuilding or part declares. */
    public record Asset(Rotations rotations, List<Skin> skins, boolean ownSkin,
                        @Nullable Connections connections, @Nullable String group,
                        boolean skinRules) {
        public static final Asset NONE = new Asset(Rotations.NONE, List.of(), false, null,
                null, true);

        public boolean declaresAnything() {
            return rotations.turns() || !skins.isEmpty() || ownSkin || connections != null
                    || group != null || !skinRules;
        }

        /** Whether a key that changes how it is laid is on. */
        public boolean lays() {
            return VariantKeys.lays(rotations, skins, connections);
        }

        @Nullable
        public Skin skin(String name) {
            for (Skin s : skins) {
                if (s.name().equals(name)) {
                    return s;
                }
            }
            return null;
        }
    }

    /**
     * What one scattered file declares. These win over the same keys on the building or
     * multibuilding it places.
     *
     * <p>A key the file does not write is null. One written to switch the building's off
     * ({@code "rotations": [0]}, {@code "skins": []}, {@code "connections": "lostcities"})
     * is not, which {@link Asset} cannot tell apart. A value that could not be read is
     * held as written and off, so the finding and what generates agree.
     */
    public record Scattered(@Nullable Rotations rotations, @Nullable List<Skin> skins,
                       @Nullable Connections connections) {
        public static final Scattered NONE = new Scattered(null, null, null);

        /** Whether a key that changes how its unit is laid is on. */
        public boolean lays() {
            return VariantKeys.lays(rotations, skins, connections);
        }
    }

    private static boolean lays(@Nullable Rotations rotations, @Nullable List<Skin> skins,
                                @Nullable Connections connections) {
        return (rotations != null && rotations.turns()) || (skins != null && !skins.isEmpty())
                || (connections != null && connections != Connections.LOSTCITIES);
    }

    /**
     * The keys one placed building answers to, each from the file whose word counts.
     *
     * <p>A scattered file's own keys come first. Below it, `rotations` is the
     * multibuilding's for a chunk of one and the building's otherwise, `skins` is every
     * level's list, widest first, and `connections` is the building's, then the
     * multibuilding's. A part's own `connections` comes before all of them and is the
     * caller's to ask.
     *
     * @param skins     every level's skin list, widest first, some of them empty
     * @param partSkins whether parts may wear their own: not where a scattered file
     *                  switches skins off
     */
    public record Keys(Rotations rotations, List<List<Skin>> skins, boolean partSkins,
                       @Nullable Connections connections) {
        /**
         * @param file  the scattered file, {@link Scattered#NONE} in a city
         * @param multi the multibuilding, {@link Asset#NONE} where it declares nothing,
         *              null only where the building stands alone
         */
        public static Keys of(Scattered file, @Nullable Asset multi, Asset building) {
            Asset above = multi == null ? Asset.NONE : multi;
            boolean skinned = file.skins == null || !file.skins.isEmpty();
            return new Keys(
                    file.rotations != null ? file.rotations : multi != null ? multi.rotations : building.rotations,
                    !skinned ? List.of()
                            : List.of(file.skins == null ? List.of() : file.skins, above.skins, building.skins),
                    skinned,
                    file.connections != null ? file.connections
                            : building.connections != null ? building.connections : above.connections);
        }
    }

    /** The keys that do nothing on a scattered file, which stands outside any city. */
    public static final List<String> NOT_ON_SCATTERED = List.of(SKINMODE, GROUP, SELECTION,
            MULTISELECTION, SKINRULES);

    /** A weighted replacement a city skin rule can choose. */
    public record Target(String block, float factor) {
    }

    /**
     * One city skin rule: blocks matching {@code match} become one of {@code to}.
     *
     * @param match     block ids, partial states, tags ({@code #ns:tag}) or palette
     *                  characters ({@code 'c'} as a one-character string in {@code chars})
     * @param chars     palette characters the rule applies to, empty for any
     * @param to        the replacements and their odds, one chosen per instance
     * @param biomes    a Lost Cities biome matcher ({@code if_any}, {@code if_all},
     *                  {@code excluding}), or null for any biome
     * @param minFloor  the lowest floor the rule applies on, cellars negative
     * @param maxFloor  the highest
     * @param buildings building or group ids the rule is limited to, empty for every one
     * @param exclude   building or group ids it never applies to
     */
    public record Rule(List<String> match, Set<Character> chars, List<Target> to,
                       @Nullable JsonObject biomes, int minFloor, int maxFloor,
                       Set<String> buildings, Set<String> exclude) {
    }

    /** What one city style declares. Inheritance is resolved by the caller. */
    public record Style(@Nullable String selection, @Nullable String multiselection,
                        @Nullable List<Rule> rules, @Nullable String inherit) {
        public static final Style NONE = new Style(null, null, null, null);
    }

    // ------------------------------------------------------------------ parsing

    /** Read a building, multibuilding or part. Problems are appended as sentences. */
    public static Asset asset(JsonObject o, List<String> problems) {
        Rotations rotations = rotations(o.get(ROTATIONS), problems);
        List<Skin> skins = skins(o.get(SKINS), problems);
        boolean own = false;
        JsonElement mode = o.get(SKINMODE);
        if (mode != null) {
            String m = string(mode);
            if ("own".equals(m)) {
                own = true;
            } else if (!"instance".equals(m)) {
                problems.add("`skinmode` must be \"own\" or \"instance\", not " + mode);
            }
        }
        Connections connections = connections(o.get(CONNECTIONS), problems);
        String group = null;
        JsonElement g = o.get(GROUP);
        if (g != null) {
            group = string(g);
            if (group == null || group.isBlank()) {
                problems.add("`group` must be a name, not " + g);
                group = null;
            }
        }
        boolean skinRules = true;
        JsonElement r = o.get(SKINRULES);
        if (r != null) {
            if (r.isJsonPrimitive() && r.getAsJsonPrimitive().isBoolean()) {
                skinRules = r.getAsBoolean();
            } else {
                problems.add("`skinrules` on a building must be true or false, not " + r);
            }
        }
        Asset a = new Asset(rotations, skins, own, connections, group, skinRules);
        return a.declaresAnything() ? a : Asset.NONE;
    }

    /** Read a scattered file. */
    public static Scattered scattered(JsonObject o, List<String> problems) {
        JsonElement r = o.get(ROTATIONS);
        Rotations rotations = null;
        if (r != null) {
            // An empty list is off, as an empty `skins` is, and not a mistake here.
            rotations = r.isJsonArray() && r.getAsJsonArray().isEmpty()
                    ? Rotations.NONE : rotations(r, problems);
        }
        List<Skin> skins = o.has(SKINS) ? skins(o.get(SKINS), problems) : null;
        Connections connections = null;
        if (o.has(CONNECTIONS)) {
            connections = connections(o.get(CONNECTIONS), problems);
            if (connections == null) {
                connections = Connections.LOSTCITIES;
            }
        }
        if (rotations == null && skins == null && connections == null) {
            return Scattered.NONE;
        }
        return new Scattered(rotations, skins, connections);
    }

    @Nullable
    private static Connections connections(@Nullable JsonElement c, List<String> problems) {
        if (c == null) {
            return null;
        }
        String s = string(c);
        Connections parsed = s == null ? null : Connections.parse(s);
        if (parsed == null) {
            problems.add("`connections` must be \"lostcities\", \"keep\" or \"settle\", not " + c);
        }
        return parsed;
    }

    /** Read a city style's keys. */
    public static Style style(JsonObject o, List<String> problems) {
        String selection = null;
        JsonElement s = o.get(SELECTION);
        if (s != null) {
            selection = string(s);
            if (!"default".equals(selection) && !"norepeat".equals(selection)) {
                problems.add("`selection` must be \"default\" or \"norepeat\", not " + s);
                selection = null;
            }
        }
        String multi = null;
        JsonElement m = o.get(MULTISELECTION);
        if (m != null) {
            multi = string(m);
            if (!"default".equals(multi) && !"deck".equals(multi)) {
                problems.add("`multiselection` must be \"default\" or \"deck\", not " + m);
                multi = null;
            }
        }
        List<Rule> rules = null;
        JsonElement r = o.get(SKINRULES);
        if (r != null) {
            rules = rules(r, problems);
        }
        String inherit = o.has("inherit") ? string(o.get("inherit")) : null;
        if (selection == null && multi == null && rules == null && inherit == null) {
            return Style.NONE;
        }
        return new Style(selection, multi, rules, inherit);
    }

    static Rotations rotations(@Nullable JsonElement e, List<String> problems) {
        if (e == null) {
            return Rotations.NONE;
        }
        float[] w = new float[4];
        if (e.isJsonArray()) {
            for (JsonElement d : e.getAsJsonArray()) {
                int i = quarter(d);
                if (i < 0) {
                    problems.add("`rotations` holds " + d + "; allowed are 0, 90, 180 and 270");
                    continue;
                }
                w[i] = 1;
            }
        } else if (e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) {
                int i = quarter(new JsonPrimitive(en.getKey()));
                Float f = number(en.getValue());
                if (i < 0 || f == null || f < 0) {
                    problems.add("`rotations` entry \"" + en.getKey() + "\": " + en.getValue()
                            + " is not a turn of 0, 90, 180 or 270 with a weight of 0 or more");
                    continue;
                }
                w[i] = f;
            }
        } else {
            problems.add("`rotations` must be a list of degrees or an object of degree to weight");
            return Rotations.NONE;
        }
        if (w[0] + w[1] + w[2] + w[3] <= 0) {
            problems.add("`rotations` allows no turn at all; the building keeps its authored facing");
            return Rotations.NONE;
        }
        return new Rotations(w);
    }

    private static int quarter(JsonElement d) {
        Float f = number(d);
        if (f == null) {
            return -1;
        }
        for (int i = 0; i < 4; i++) {
            if (f == DEGREES[i]) {
                return i;
            }
        }
        return -1;
    }

    static List<Skin> skins(@Nullable JsonElement e, List<String> problems) {
        if (e == null) {
            return List.of();
        }
        if (!e.isJsonArray()) {
            problems.add("`skins` must be a list of skins");
            return List.of();
        }
        List<Skin> out = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (JsonElement el : e.getAsJsonArray()) {
            if (!el.isJsonObject()) {
                problems.add("a `skins` entry must be an object, not " + el);
                continue;
            }
            JsonObject o = el.getAsJsonObject();
            String name = o.has("name") ? string(o.get("name")) : null;
            if (name == null || name.isBlank()) {
                problems.add("a `skins` entry has no `name`");
                continue;
            }
            if (!names.add(name)) {
                problems.add("skin `" + name + "` is listed twice; the first is used");
                continue;
            }
            Float factor = o.has("factor") ? number(o.get("factor")) : Float.valueOf(1);
            if (factor == null || factor < 0) {
                problems.add("skin `" + name + "`: `factor` must be a number of 0 or more");
                factor = 1f;
            }
            String palette = o.has("palette") ? string(o.get("palette")) : null;
            Map<String, String> map = new LinkedHashMap<>();
            JsonElement me = o.get("map");
            if (me != null) {
                if (me.isJsonObject()) {
                    for (Map.Entry<String, JsonElement> en : me.getAsJsonObject().entrySet()) {
                        String v = string(en.getValue());
                        if (v == null) {
                            problems.add("skin `" + name + "`: map entry `" + en.getKey()
                                    + "` must name a block");
                        } else {
                            map.put(en.getKey(), v);
                        }
                    }
                } else {
                    problems.add("skin `" + name + "`: `map` must be an object of block to block");
                }
            }
            Set<String> keep = new LinkedHashSet<>(strings(o.get("keep"), "skin `" + name + "`: `keep`", problems));
            boolean commands = bool(o.get("commands"));
            boolean fin = bool(o.get("final"));
            out.add(new Skin(name, factor, palette, Collections.unmodifiableMap(map),
                    Collections.unmodifiableSet(keep), commands, fin));
        }
        return List.copyOf(out);
    }

    static List<Rule> rules(JsonElement e, List<String> problems) {
        if (!e.isJsonArray()) {
            problems.add("`skinrules` on a city style must be a list of rules");
            return List.of();
        }
        List<Rule> out = new ArrayList<>();
        int i = 0;
        for (JsonElement el : e.getAsJsonArray()) {
            i++;
            String at = "skin rule " + i;
            if (!el.isJsonObject()) {
                problems.add(at + " must be an object");
                continue;
            }
            JsonObject o = el.getAsJsonObject();
            List<String> match = strings(o.get("match"), at + ": `match`", problems);
            Set<Character> chars = new LinkedHashSet<>();
            for (String c : strings(o.get("chars"), at + ": `chars`", problems)) {
                if (c.length() == 1) {
                    chars.add(c.charAt(0));
                } else {
                    problems.add(at + ": `chars` entry \"" + c + "\" is not one character");
                }
            }
            if (match.isEmpty() && chars.isEmpty()) {
                problems.add(at + " matches nothing: give `match` (blocks, states, #tags) or `chars`");
                continue;
            }
            List<Target> to = new ArrayList<>();
            JsonElement te = o.get("to");
            if (te != null && te.isJsonPrimitive()) {
                to.add(new Target(te.getAsString(), 1));
            } else if (te != null && te.isJsonArray()) {
                for (JsonElement t : te.getAsJsonArray()) {
                    if (t.isJsonPrimitive()) {
                        to.add(new Target(t.getAsString(), 1));
                    } else if (t.isJsonObject() && t.getAsJsonObject().has("block")) {
                        Float f = t.getAsJsonObject().has("factor")
                                ? number(t.getAsJsonObject().get("factor")) : Float.valueOf(1);
                        String b = string(t.getAsJsonObject().get("block"));
                        if (b == null || f == null || f < 0) {
                            problems.add(at + ": a `to` entry needs a `block` and a `factor` of 0 or more");
                        } else {
                            to.add(new Target(b, f));
                        }
                    } else {
                        problems.add(at + ": a `to` entry must be a block or {block, factor}");
                    }
                }
            }
            if (to.isEmpty()) {
                problems.add(at + " has no `to`");
                continue;
            }
            JsonObject when = o.has("when") && o.get("when").isJsonObject()
                    ? o.getAsJsonObject("when") : new JsonObject();
            JsonObject biomes = null;
            if (when.has("biomes")) {
                if (when.get("biomes").isJsonObject()) {
                    biomes = when.getAsJsonObject("biomes");
                } else {
                    problems.add(at + ": `when.biomes` must be a matcher object (if_any, if_all, excluding)");
                }
            }
            int minFloor = when.has("minfloor") && number(when.get("minfloor")) != null
                    ? number(when.get("minfloor")).intValue() : Integer.MIN_VALUE;
            int maxFloor = when.has("maxfloor") && number(when.get("maxfloor")) != null
                    ? number(when.get("maxfloor")).intValue() : Integer.MAX_VALUE;
            Set<String> buildings = new LinkedHashSet<>(strings(when.get("buildings"), at + ": `when.buildings`", problems));
            Set<String> exclude = new LinkedHashSet<>(strings(when.get("excluding"), at + ": `when.excluding`", problems));
            out.add(new Rule(List.copyOf(match), Collections.unmodifiableSet(chars), List.copyOf(to),
                    biomes, minFloor, maxFloor, Collections.unmodifiableSet(buildings),
                    Collections.unmodifiableSet(exclude)));
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ rolls

    /**
     * A seeded hash of several numbers. SplitMix64's finaliser over each in turn.
     *
     * <p>Used instead of {@link java.util.Random} so a roll depends only on its inputs:
     * the world seed, the instance's coordinates and what is being rolled, never on
     * how many rolls came before or which thread asked first.
     */
    public static long mix(long seed, long... parts) {
        long h = seed ^ 0x9E3779B97F4A7C15L;
        for (long p : parts) {
            h += p * 0xBF58476D1CE4E5B9L + 0x94D049BB133111EBL;
            h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
            h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
            h ^= h >>> 31;
        }
        return h;
    }

    /** A hash as a number in [0, 1). */
    public static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    /** A roll in [0, 1) that depends on these numbers and nothing else. */
    public static double roll(long seed, long... parts) {
        return unit(mix(seed, parts));
    }

    /** A stable number for a name, for mixing into a roll. */
    public static long name(String s) {
        long h = 1125899906842597L;
        for (int i = 0; i < s.length(); i++) {
            h = 31 * h + s.charAt(i);
        }
        return h;
    }

    /** The index a roll in [0, 1) lands on, by weight. The first positive weight if all are lost to rounding. */
    public static int pickWeighted(float[] weights, double u) {
        double total = 0;
        for (float w : weights) {
            total += Math.max(0, w);
        }
        if (total <= 0) {
            return 0;
        }
        double at = u * total;
        int last = 0;
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] <= 0) {
                continue;
            }
            last = i;
            if (at < weights[i]) {
                return i;
            }
            at -= weights[i];
        }
        return last;
    }

    /** What one instance wears: the name rolled, and each level's skin of that name, widest first. */
    public record Worn(@Nullable String name, List<Skin> layers) {
    }

    /**
     * Roll one look over several skin lists, widest level first: the first list that has
     * any decides the name, and every narrower one adds its own skin of that name.
     */
    public static Worn wear(double u, List<List<Skin>> levels) {
        String name = null;
        List<Skin> layers = new ArrayList<>();
        for (List<Skin> level : levels) {
            Skin s = null;
            if (name == null) {
                s = pickSkin(level, u);
            } else {
                for (Skin k : level) {
                    if (k.name().equals(name)) {
                        s = k;
                    }
                }
            }
            if (s != null) {
                name = s.name();
                layers.add(s);
            }
        }
        return new Worn(name, List.copyOf(layers));
    }

    /** The skin a roll lands on, or null for an empty list. */
    @Nullable
    public static Skin pickSkin(List<Skin> skins, double u) {
        if (skins.isEmpty()) {
            return null;
        }
        float[] w = new float[skins.size()];
        for (int i = 0; i < w.length; i++) {
            w[i] = skins.get(i).factor();
        }
        return skins.get(pickWeighted(w, u));
    }

    // ------------------------------------------------------------------ turning

    /**
     * Where cell (x, z) of a grid {@code dimX} by {@code dimZ} goes after
     * {@code quarters} clockwise quarter turns. A quarter turn takes (x, z) to
     * (dimZ - 1 - z, x) on a grid dimZ by dimX, which is Lost Cities' own
     * {@code Transform.ROTATE_90} at chunk size and Minecraft's CLOCKWISE_90.
     *
     * @return {x, z}
     */
    public static int[] turnCell(int quarters, int x, int z, int dimX, int dimZ) {
        int q = Math.floorMod(quarters, 4);
        for (int i = 0; i < q; i++) {
            int nx = dimZ - 1 - z;
            int nz = x;
            x = nx;
            z = nz;
            int t = dimX;
            dimX = dimZ;
            dimZ = t;
        }
        return new int[]{x, z};
    }

    /** A grid's size along one axis after {@code quarters} quarter turns, from its sizes along that axis and the other. */
    public static int turnedSize(int quarters, int along, int across) {
        return Math.floorMod(quarters, 2) == 0 ? along : across;
    }

    /**
     * Turn a multibuilding's {@code buildings[x][z]} grid.
     *
     * @return the turned grid, indexed the same way
     */
    public static List<List<String>> turnGrid(int quarters, List<List<String>> grid, int dimX, int dimZ) {
        int nx = turnedSize(quarters, dimX, dimZ);
        int nz = turnedSize(quarters, dimZ, dimX);
        String[][] out = new String[nx][nz];
        for (int x = 0; x < dimX; x++) {
            for (int z = 0; z < dimZ; z++) {
                int[] t = turnCell(quarters, x, z, dimX, dimZ);
                out[t[0]][t[1]] = grid.get(x).get(z);
            }
        }
        List<List<String>> result = new ArrayList<>();
        for (int x = 0; x < nx; x++) {
            List<String> row = new ArrayList<>();
            Collections.addAll(row, out[x]);
            result.add(Collections.unmodifiableList(row));
        }
        return Collections.unmodifiableList(result);
    }

    private static final Pattern TRIPLE = Pattern.compile(
            "(?<![\\w~^.])(~(-?\\d*\\.?\\d+)?)(\\s+)(~(-?\\d*\\.?\\d+)?)(\\s+)(~(-?\\d*\\.?\\d+)?)(?![\\w.])");
    private static final Pattern NBT_YAW = Pattern.compile("(Rotation:\\[)(-?\\d*\\.?\\d+)(f?)(,)");
    private static final Pattern KEY_YAW = Pattern.compile("(?<![\\w])(yaw:)(-?\\d*\\.?\\d+)(f?)(?![\\w.])");

    /**
     * Turn what a command says about positions and headings: every {@code ~x ~y ~z}
     * triple, an entity's {@code Rotation:[yaw,pitch]} and a {@code yaw:} value.
     * Block states are turned by the caller, which needs the game's block registry.
     *
     * <p>Not turned: {@code ^ ^ ^} (local to the executor's heading, which a command
     * block does not have), absolute coordinates, and anything a mod's command reads
     * in its own grammar. A command block acting on its own block ({@code ~ ~ ~}) is
     * unchanged, which is how most packs write them.
     */
    public static String turnCommandGeometry(String command, int quarters) {
        int q = Math.floorMod(quarters, 4);
        if (q == 0) {
            return command;
        }
        Matcher m = TRIPLE.matcher(command);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            double dx = offset(m.group(2));
            double dz = offset(m.group(8));
            double nx = dx;
            double nz = dz;
            for (int i = 0; i < q; i++) {
                double t = -nz;
                nz = nx;
                nx = t;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    tilde(nx) + m.group(3) + m.group(4) + m.group(6) + tilde(nz)));
        }
        m.appendTail(sb);
        String out = sb.toString();
        out = replaceYaw(NBT_YAW, out, q);
        out = replaceYaw(KEY_YAW, out, q);
        return out;
    }

    private static String replaceYaw(Pattern p, String s, int q) {
        Matcher m = p.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            double v = Double.parseDouble(m.group(2));
            double t = ((v + 90.0 * q + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
            String g4 = m.groupCount() >= 4 && m.group(4) != null ? m.group(4) : "";
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + number(t) + m.group(3) + g4));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static double offset(@Nullable String s) {
        return s == null || s.isEmpty() ? 0 : Double.parseDouble(s);
    }

    private static String tilde(double v) {
        return v == 0 ? "~" : "~" + number(v);
    }

    private static String number(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return Long.toString((long) v);
        }
        return Double.toString(v);
    }

    private static final String[] SIDES = {"north", "east", "south", "west"};

    /**
     * A property name after a turn, for properties named by a side (a pane's
     * {@code north}, a wall's {@code east}). Others come back as they are.
     */
    public static String turnSideName(String property, int quarters) {
        for (int i = 0; i < 4; i++) {
            if (SIDES[i].equals(property)) {
                return SIDES[Math.floorMod(i + quarters, 4)];
            }
        }
        return property;
    }

    // ------------------------------------------------------------------ JSON helpers

    @Nullable
    private static String string(JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()
                ? e.getAsString() : null;
    }

    @Nullable
    private static Float number(JsonElement e) {
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (p.isNumber()) {
            return p.getAsFloat();
        }
        if (p.isString()) {
            try {
                return Float.parseFloat(p.getAsString().trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    static boolean bool(@Nullable JsonElement e) {
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() && e.getAsBoolean();
    }

    private static List<String> strings(@Nullable JsonElement e, String what, List<String> problems) {
        if (e == null) {
            return List.of();
        }
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            return List.of(e.getAsString());
        }
        if (!e.isJsonArray()) {
            problems.add(what + " must be a list of names");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        JsonArray a = e.getAsJsonArray();
        for (JsonElement el : a) {
            String s = string(el);
            if (s == null) {
                problems.add(what + " holds " + el + ", which is not a name");
            } else {
                out.add(s);
            }
        }
        return out;
    }
}
