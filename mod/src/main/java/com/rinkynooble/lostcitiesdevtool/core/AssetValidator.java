package com.rinkynooble.lostcitiesdevtool.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules, applied to one asset file at a time.
 *
 * <p>Every rule here reproduces a failure that has been observed in a running world,
 * and every one of them currently surfaces only during chunk generation, long after
 * the file was read. Checking at load turns a wall of failed chunks into one line
 * naming a file and a line number.
 *
 * <p>Only single-file rules live here. Anything needing the merged view of several
 * assets, such as whether a palette character resolves after inheritance, cannot be
 * decided from one file and is left to generation.
 */
public final class AssetValidator {

    /** Levels a condition can be decided from without knowing anything else. */
    private static final List<String> LEVEL_KEYS =
            List.of("top", "ground", "cellar", "floor", "range");

    private static final List<String> CONDITION_KEYS = List.of(
            "top", "ground", "cellar", "isbuilding", "issphere", "floor",
            "chunkx", "chunkz", "range", "inpart", "belowpart", "inbuilding", "inbiome");

    /** See {@link #strictOptionalFields(boolean)}. */
    private static volatile boolean strictOptionalFields;

    private AssetValidator() {
    }

    /**
     * Says what a wrong-typed optional field does on this game.
     *
     * <p>In the DataFixerUpper 1.20.1 ships it reads as absent, so the file loads and the
     * field does nothing. From 1.21 it is an error: the server stops at start and
     * Minecraft names the file. Measured on Lost Cities 8.4.6 and 9.5.6 for a monorail
     * list, a string under {@code top} and {@code floor}, a number under {@code top}
     * and a boolean under {@code floor}. {@code /reload} does not re-read these, so a
     * bad edit reaches this check first and fails the next start.
     */
    public static void strictOptionalFields(boolean strict) {
        strictOptionalFields = strict;
    }

    public static List<Finding> validate(String file, String kind, JsonObject json,
                                         String rawText) {
        List<Finding> out = new ArrayList<>();
        switch (kind) {
            case "buildings" -> {
                checkBuilding(out, file, json, rawText);
                checkInlinePalette(out, file, json, rawText);
            }
            case "palettes" -> checkPalette(out, file, json, rawText);
            case "parts" -> {
                checkPart(out, file, json, rawText);
                checkInlinePalette(out, file, json, rawText);
            }
            case "worldstyles" -> checkWorldStyle(out, file, json, rawText);
            case "conditions" -> checkCondition(out, file, json, rawText);
            default -> {
            }
        }
        return out;
    }

    /**
     * An inline palette is an object holding a list, not a list.
     *
     * <p>{@code "palette": {"palette": [...]}}, the same shape a palette asset has,
     * which is how the mod's own {@code building7} and {@code park_trees} are
     * written. A bare list decodes as no palette at all rather than as an error, so
     * the asset keeps its characters and resolves none of them, and what it draws is
     * air. Nothing reports it: the file loads, the building generates, and it is
     * empty.
     */
    private static void checkInlinePalette(List<Finding> out, String file,
                                           JsonObject json, String raw) {
        JsonElement inline = json.get("palette");
        if (inline == null || inline.isJsonObject()) {
            return;
        }
        out.add(Finding.error(file, lineOf(raw, "palette"),
                "'palette' is " + (inline.isJsonArray() ? "a list" : "a value")
                        + ", and it takes an object holding one",
                "Write it as \"palette\": {\"palette\": [ ... ]}, the same shape a "
                        + "palette asset has. A bare list is read as no palette, so "
                        + "every character here resolves to nothing and the asset "
                        + "draws air, with nothing logged to say why"));
    }

    // -------------------------------------------------------------- worldstyles

    /**
     * The three monorail keys take a plain string, and the other families do not.
     *
     * <p>{@code MonorailParts} declares {@code both}, {@code vertical} and
     * {@code station} as {@code Codec.STRING.optionalFieldOf(key, default)}.
     * Highways and railways go through {@code Tools.listOrStringList}, which takes
     * either. So a list under a monorail key is not a longer row.
     *
     * <p><b>It is not a load error either.</b> The optional field codec in the
     * DataFixerUpper 1.20.1 ships, 6.0.8, answers a value it cannot parse with an
     * empty result rather than a failure, so the world style loads and the key
     * takes Lost Cities' own default part. Measured: a world style with a list
     * there boots cleanly. The parts the author named simply never appear, which is
     * why this is worth checking: nothing else says so.
     */
    private static void checkWorldStyle(List<Finding> out, String file,
                                        JsonObject json, String raw) {
        JsonElement parts = json.get("parts");
        if (parts == null || !parts.isJsonObject()) {
            return;
        }
        JsonElement monorails = parts.getAsJsonObject().get("monorails");
        if (monorails == null || !monorails.isJsonObject()) {
            return;
        }
        JsonObject o = monorails.getAsJsonObject();
        for (String key : List.of("both", "vertical", "station")) {
            JsonElement value = o.get(key);
            if (value != null && !value.isJsonPrimitive()) {
                out.add(Finding.error(file, lineOf(raw, key),
                        "'" + key + "' is " + (value.isJsonArray() ? "a list"
                                : "an object") + ", and it takes one part name",
                        "The monorail keys are plain strings, unlike the highway and "
                                + "railway keys beside them, which accept either a "
                                + "name or a list of them. " + (strictOptionalFields
                                ? "Lost Cities refuses this, so the server stops at its "
                                + "next start with an error naming this file"
                                : "Lost Cities reads this as "
                                + "no value and uses its own monorails_" + key
                                + " instead, so the parts named here never appear "
                                + "and nothing says so")));
            }
        }
    }

    // ---------------------------------------------------------------- buildings

    private static void checkBuilding(List<Finding> out, String file, JsonObject json,
                                      String raw) {
        if (!json.has("filler")) {
            out.add(Finding.error(file, 1, "no 'filler'",
                    "'filler' is required. It is the character used below the building, "
                            + "and it resolves against the BUILDING's palette, not the part's"));
        }
        if (!json.has("parts") || !json.get("parts").isJsonArray()
                || json.getAsJsonArray("parts").isEmpty()) {
            out.add(Finding.error(file, 1, "no 'parts'", "'parts' is required and must not be empty"));
            return;
        }

        JsonArray parts = json.getAsJsonArray("parts");
        boolean hasFallback = false;
        List<String> unprovable = new ArrayList<>();
        List<String> deadReported = new ArrayList<>();

        for (JsonElement e : parts) {
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject ref = e.getAsJsonObject();

            // A test the codec cannot parse is read as no test, because every one
            // of them is an optional field, and optional fields in the codec
            // library 1.20.1 ships answer a bad value with absence. "top": "yes"
            // therefore places the part on every level, roofs included.
            for (String key : List.of("ground", "top", "cellar", "floor")) {
                boolean number = key.equals("floor");
                if (!ref.has(key) || deadReported.contains(key)
                        || (strictOptionalFields
                                ? Levels.exactType(ref.get(key), number)
                                : (number ? Levels.integer(ref.get(key))
                                : Levels.bool(ref.get(key))) != null)) {
                    continue;
                }
                deadReported.add(key);
                out.add(Finding.error(file, lineOf(raw, key),
                        "'" + key + "' is written as " + ref.get(key) + ", which is not "
                                + (number ? "a number" : "true or false"),
                        strictOptionalFields
                                ? "Lost Cities refuses this, so the server stops at its "
                                + "next start with an error naming this file"
                                : "Lost Cities reads a value it cannot parse as no test at all, "
                                + "so this part is placed as if '" + key
                                + "' were not there"));
            }
            for (String dead : List.of("inpart", "belowpart")) {
                if (ref.has(dead) && !deadReported.contains(dead)) {
                    deadReported.add(dead);
                    out.add(Finding.error(file, lineOf(raw, dead),
                            "'" + dead + "' in a building's parts list never matches",
                            "The floor loop has no current part yet and passes the literal "
                                    + "<none>, so neither key can match. 'belowpart' also tests "
                                    + "the current part rather than the one below, in every "
                                    + "version that declares it. Select by height with 'floor', "
                                    + "'range', 'ground' and 'top'"));
                }
            }
            if (ref.has("range")) {
                String value = Levels.string(ref.get("range"));
                if (value == null) {
                    out.add(Finding.error(file, lineOf(raw, "range"),
                            "'range' is not text", "It is two integers in a string, "
                                    + "as in \"0,2\". " + (strictOptionalFields
                                    ? "Lost Cities refuses anything else, so the server "
                                    + "stops at its next start with an error naming this file"
                                    : "Anything else is read as no "
                                    + "range, so this part applies at every level")));
                    continue;
                }
                if (Levels.range(value) == null) {
                    out.add(Finding.error(file, lineOf(raw, "range"),
                            "range \"" + value + "\" does not parse as two integers",
                            "The mod throws 'Bad range specification: " + value + "!'. "
                                    + "Write two integers separated by a comma and no space"));
                } else if (Levels.numbers(value) > 2) {
                    out.add(Finding.warn(file, lineOf(raw, "range"),
                            "range \"" + value + "\" has more than two numbers",
                            "The mod reads the first two and discards the rest, silently. "
                                    + "The floor range in effect is not the one written"));
                }
            }
            boolean conditioned = CONDITION_KEYS.stream().anyMatch(ref::has);
            if (!conditioned) {
                hasFallback = true;
            }
            for (String k : CONDITION_KEYS) {
                if (ref.has(k) && !LEVEL_KEYS.contains(k) && !unprovable.contains(k)) {
                    unprovable.add(k);
                }
            }
        }

        if (hasFallback) {
            return;
        }
        if (!unprovable.isEmpty()) {
            out.add(Finding.error(file, 1,
                    "no unconditioned part reference, and coverage cannot be proven "
                            + "because " + unprovable + " depend on more than the level index",
                    "Add one entry in 'parts' with no condition keys on it"));
            return;
        }

        // A building does not have to declare bounds. Conditions written as top true
        // and top false cover every level at any height, which is what the mod's own
        // content does. So every height the building can be generated at is checked,
        // and the first that leaves a level uncovered is reported.
        //
        // Declared bounds narrow that, and do not pin it. Lost Cities rolls a height
        // from the profile and then clamps it, min against maxfloors and max against
        // minfloors, so every height from the lower bound to the larger of the two is
        // reachable. Checking the top one alone passed a building whose conditions
        // only worked at full height. Where a bound is missing the profile decides,
        // and the default profile's minimum is 0.
        int maxFloors = intOr(json, "maxfloors", -1);
        int minFloors = intOr(json, "minfloors", -1);
        int maxCellars = intOr(json, "maxcellars", -1);
        int minCellars = intOr(json, "mincellars", -1);
        boolean bounded = maxFloors >= 0 || minFloors >= 0;

        int topTo = bounded ? Math.max(maxFloors, minFloors) : PROBED_MAX_FLOORS;
        int topFrom = minFloors >= 0 ? Math.min(minFloors, topTo) : 0;
        int deepTo = maxCellars >= 0 || minCellars >= 0
                ? Math.max(maxCellars, minCellars) : PROBED_MAX_CELLARS;
        int deepFrom = minCellars >= 0 ? Math.min(minCellars, deepTo) : 0;

        for (int deepest = deepFrom; deepest <= deepTo; deepest++) {
            for (int top = topFrom; top <= topTo; top++) {
                List<Integer> uncovered = new ArrayList<>();
                for (int level = -deepest; level <= top; level++) {
                    boolean matched = false;
                    for (JsonElement e : parts) {
                        if (e.isJsonObject()
                                && Levels.matches(e.getAsJsonObject(), level, top)) {
                            matched = true;
                            break;
                        }
                    }
                    if (!matched) {
                        uncovered.add(level);
                    }
                }
                if (uncovered.isEmpty()) {
                    continue;
                }
                String at = !bounded
                        ? "This building declares no floor bounds, so the profile decides "
                          + "the height. At " + (top + 1) + " storeys and " + deepest
                          + " cellars, which the profile can roll, those levels match "
                          + "nothing."
                        : top == topTo
                        ? "Levels run -" + deepest + " to " + top + " INCLUSIVE, so "
                          + "'maxfloors': " + top + " is a " + (top + 1) + "-storey building."
                        : "Its bounds let it be generated " + (top + 1) + " storeys "
                          + "tall with " + deepest + " cellars, not only at its full "
                          + "height, and at that height these levels match nothing.";
                out.add(Finding.error(file, lineOf(raw, "parts"),
                        "levels " + uncovered + " match no part",
                        at + " Generation throws 'Misconfiguration! Floor were generated "
                           + "for a building where no part condition matches!', and every "
                           + "chunk that queries this one fails the same way"));
                return;
            }
        }
    }

    /** The profile's own maximums, used when a building declares no bounds. */
    private static final int PROBED_MAX_FLOORS = 20;
    private static final int PROBED_MAX_CELLARS = 3;

    // ----------------------------------------------------------------- palettes

    private static void checkPalette(List<Finding> out, String file, JsonObject json,
                                     String raw) {
        if (!json.has("palette") || !json.get("palette").isJsonArray()) {
            return;
        }
        for (JsonElement e : json.getAsJsonArray("palette")) {
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject entry = e.getAsJsonObject();
            String c = strOr(entry, "char");
            if (c == null || c.isEmpty()) {
                out.add(Finding.error(file, lineOf(raw, "char"), "palette entry with no 'char'",
                        "An empty 'char' throws at load with a string index out of range"));
                continue;
            }
            char key = c.charAt(0);
            if (Character.isSurrogate(key)) {
                out.add(Finding.error(file, lineOf(raw, "\"" + c + "\""),
                        "char " + quoted(c) + " starts above U+FFFF",
                        "The mod keeps the leading surrogate only, so every character in the "
                                + "same block of 1024 collapses onto one key. In a part's slices "
                                + "it also occupies two positions and shifts the layer"));
            } else if (c.length() > 1) {
                out.add(Finding.warn(file, lineOf(raw, "\"" + c + "\""),
                        "char " + quoted(c) + " is " + c.length() + " characters",
                        "The mod registers '" + key + "' and discards the rest, silently"));
            }

            for (String k : List.of("loot", "mob")) {
                String kv = strOr(entry, k);
                if (kv != null && kv.contains("/")) {
                    String v = kv;
                    out.add(Finding.error(file, lineOf(raw, k),
                            "'" + k + "': \"" + v + "\" looks like an ID, but '" + k
                                    + "' names a Condition",
                            "Wrap it in a one-entry condition and name that. Generation throws "
                                    + "'Error getting resource " + v + "!' during the "
                                    + "post-generation pass, which leaves chests that open, are "
                                    + "empty, and render invisible"));
                }
            }

            checkBlockId(out, file, raw, quoted(c), entry);

            if (entry.has("blocks") && entry.get("blocks").isJsonArray()) {
                for (JsonElement b : entry.getAsJsonArray("blocks")) {
                    if (b.isJsonObject()) {
                        if (b.isJsonObject()) {
                            checkBlockId(out, file, raw, quoted(c), b.getAsJsonObject());
                        }
                    }
                }
                checkWeightedList(out, file, raw, quoted(c), entry.getAsJsonArray("blocks"));
            }
        }
    }

    /**
     * A {@code block} value has to be a legal resource location.
     *
     * <p>Everything before the optional {@code [state]} is handed to
     * {@code ResourceLocation}, whose path accepts only {@code [a-z0-9/._-]}. A 1.12
     * style {@code block@meta} suffix therefore throws a {@code ResourceLocationException}
     * rather than being ignored, and the palette that carries it cannot be built at
     * all: every character in it, not only the one at fault, becomes unavailable.
     *
     * <p>Lost Cities 7.4.12 ships one such file itself,
     * {@code lostcities:bricks_desert_redsand}, holding
     * {@code "block": "minecraft:red_sandstone@2"}. It survives unnoticed because
     * assets are built on demand, so nothing sees it until a style selects it.
     */
    private static void checkBlockId(List<Finding> out, String file, String raw,
                                     String c, JsonObject entry) {
        if (!entry.has("block") || !entry.get("block").isJsonPrimitive()) {
            return;
        }
        String value = entry.get("block").getAsString();
        int state = value.indexOf('[');
        String id = state < 0 ? value : value.substring(0, state);
        for (int i = 0; i < id.length(); i++) {
            char ch = id.charAt(i);
            boolean legal = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '.' || ch == '-' || ch == '/' || ch == ':';
            if (legal) {
                continue;
            }
            out.add(Finding.error(file, lineOf(raw, value),
                    "char " + c + ": '" + value + "' is not a block id, because of '"
                            + ch + "'",
                    "A block id accepts only [a-z0-9/._-] and one colon. A '@meta' "
                            + "suffix is 1.12 syntax and throws here. The whole palette "
                            + "fails to build, so every character in this file stops "
                            + "resolving, not only this one"));
            return;
        }
    }

    /** A weighted list fills a fixed array of 128 slots, in list order. */
    private static void checkWeightedList(List<Finding> out, String file, String raw,
                                          String label, JsonArray blocks) {
        int total = 0;
        int running = 0;
        for (int i = 0; i < blocks.size(); i++) {
            if (!blocks.get(i).isJsonObject()) {
                continue;
            }
            JsonObject b = blocks.get(i).getAsJsonObject();
            int weight = intOr(b, "random", 0);
            if (running >= 128) {
                String where = strOr(b, "block");
                out.add(Finding.error(file, lineOf(raw, where == null
                                ? "random" : where),
                        "char " + label + " entry " + i + " is unreachable, 128 slots "
                                + "already filled",
                        "The list fills 128 slots in order. Put the large catch-all entry "
                                + "last, which is the mod's own idiom"));
                break;
            }
            running += weight;
            total += weight;
        }
        if (total < 128) {
            out.add(Finding.error(file, lineOf(raw, "blocks"),
                    "char " + label + " weighted list totals " + total + ", must reach 128",
                    "The mod throws 'Not enough blocks in the random list'. Add a catch-all "
                            + "entry last with a large weight"));
        }
    }

    // -------------------------------------------------------------------- parts

    private static void checkPart(List<Finding> out, String file, JsonObject json,
                                  String raw) {
        int xsize = intOr(json, "xsize", -1);
        int zsize = intOr(json, "zsize", -1);
        if (xsize <= 0 || zsize <= 0 || !json.has("slices")) {
            return;
        }
        if (json.has("metadata")) {
            out.add(Finding.error(file, lineOf(raw, "metadata"), "key is 'meta', not 'metadata'",
                    "'metadata' parses into nothing and is never read"));
        }
        if (!json.get("slices").isJsonArray()) {
            out.add(Finding.error(file, lineOf(raw, "slices"),
                    "'slices' is not a list of layers",
                    "Each layer is a list of rows, and a row is a string of "
                            + "palette characters"));
            return;
        }
        JsonArray slices = json.getAsJsonArray("slices");
        int expected = xsize * zsize;
        for (int y = 0; y < slices.size(); y++) {
            if (!slices.get(y).isJsonArray()) {
                continue;
            }
            JsonArray layer = slices.get(y).getAsJsonArray();
            int units = 0;
            for (JsonElement row : layer) {
                String text = scalar(row);
                if (text != null) {
                    units += text.length();
                }
            }
            if (units == expected) {
                continue;
            }
            // A layer is read as one flat string, charAt(z * xsize + x), so row breaks
            // in the JSON are formatting and only the total matters.
            String detail = "layer " + y + " holds " + units + " characters, expected "
                    + expected + " (" + xsize + " x " + zsize + ")";
            if (units < expected) {
                out.add(Finding.error(file, lineOf(raw, firstRow(layer)), detail,
                        "Generation fails the chunk with 'String index out of range: "
                                + (expected - 1) + "'"));
            } else {
                out.add(Finding.error(file, lineOf(raw, firstRow(layer)), detail,
                        "Too many characters is silent. Everything after the extra one "
                                + "shifts along, and the tail past position " + (expected - 1)
                                + " is never read"));
            }
        }
    }

    /**
     * A Condition: a weighted list of values, each with the tests that place it.
     *
     * <p>Nothing checked conditions until now, and `Conditions.entriesOf` was written
     * to lean on a check that did not exist. It turns an unreadable {@code factor}
     * into {@code 1.0} and an unreadable {@code value} into the empty string, on the
     * reasoning that the entry is still there and should still be shown. That is
     * fine as far as it goes, but it means {@code /lcdev condition} prints a share
     * worked out from a number nobody wrote, and says nothing. In a tool whose whole
     * job is reporting a pack accurately, a plausible wrong number is worse than a
     * refusal, so the refusal belongs here.
     *
     * <p>{@code factor} and {@code value} are both required by the codec: they are
     * plain fields on {@code ConditionPart} where every test is an {@code Optional}.
     */
    private static void checkCondition(List<Finding> out, String file,
                                       JsonObject json, String raw) {
        if (!json.has("values") || !json.get("values").isJsonArray()) {
            out.add(Finding.error(file, lineOf(raw, "values"),
                    "a condition needs a 'values' list",
                    "Each entry is an object with a 'factor', a 'value', and "
                            + "optionally the tests deciding where it applies"));
            return;
        }
        JsonArray values = json.getAsJsonArray("values");
        if (values.isEmpty()) {
            out.add(Finding.warn(file, lineOf(raw, "values"),
                    "'values' is empty, so this condition chooses nothing",
                    "Anything pointing at it gets no value at all"));
            return;
        }
        float total = 0;
        boolean totalKnown = true;
        for (int i = 0; i < values.size(); i++) {
            if (!values.get(i).isJsonObject()) {
                out.add(Finding.error(file, lineOf(raw, "values"),
                        "entry " + i + " is not an object",
                        "Each entry is an object with a 'factor' and a 'value'"));
                totalKnown = false;
                continue;
            }
            JsonObject entry = values.get(i).getAsJsonObject();
            Float factor = numberOr(entry, "factor");
            if (factor == null) {
                totalKnown = false;
                out.add(Finding.error(file, lineOf(raw, "factor"),
                        "entry " + i + " has no readable 'factor'",
                        entry.has("factor")
                                ? "It is written as " + entry.get("factor")
                                        + ", which is not a number. The tool reports "
                                        + "it as 1.0 and its share comes out wrong"
                                : "'factor' is required, and is a weight against the "
                                        + "other entries rather than a chance"));
            } else {
                total += factor;
                if (factor < 0) {
                    out.add(Finding.warn(file, lineOf(raw, "factor"),
                            "entry " + i + " has a negative factor, " + factor,
                            "A factor is a weight against its siblings, so a negative "
                                    + "one makes every share in this file meaningless"));
                }
            }
            if (strOr(entry, "value") == null) {
                out.add(Finding.error(file, lineOf(raw, "value"),
                        "entry " + i + " has no readable 'value'",
                        "'value' is required, and names what this entry chooses"));
            }
            for (String key : entry.keySet()) {
                if (key.equals("factor") || key.equals("value")
                        || CONDITION_KEYS.contains(key)) {
                    continue;
                }
                out.add(Finding.warn(file, lineOf(raw, key),
                        "entry " + i + " has a key nothing reads: " + key,
                        "The codec keeps 'factor', 'value' and the tests "
                                + String.join(", ", CONDITION_KEYS)
                                + ". Anything else parses into nothing"));
            }
        }
        if (totalKnown && total <= 0) {
            out.add(Finding.warn(file, lineOf(raw, "values"),
                    "the factors total " + total + ", so no entry can be chosen",
                    "A factor is a weight against its siblings, and a total of zero "
                            + "leaves nothing to weigh"));
        }
    }

    /** A number, or null when the key is missing or written as something else. */
    private static Float numberOr(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()) {
            return null;
        }
        try {
            return json.get(key).getAsFloat();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstRow(JsonArray layer) {
        String first = layer.isEmpty() ? null : scalar(layer.get(0));
        return first == null ? "slices" : first;
    }

    // ------------------------------------------------------------------- helpers

    /**
     * A number, or the fallback when the key is missing <b>or holds something
     * else</b>.
     *
     * <p>Every accessor here tolerates the wrong type on purpose. This runs as a
     * datapack load listener over files people edit by hand, so a string where a
     * number belongs is not an exceptional case, it is the ordinary one. Asking Gson
     * for the wrong type throws, the listener catches it, and the file is reported as
     * "could not check" with none of its other faults found: the checker gives up
     * exactly on the files most likely to be broken.
     */
    private static int intOr(JsonObject json, String key, int fallback) {
        JsonElement e = json.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            return fallback;
        }
        return e.getAsInt();
    }

    /** Text, or null when the key is missing or holds an object or a list. */
    @Nullable
    private static String strOr(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    /** Text of any element, or null where it is not a scalar. */
    @Nullable
    private static String scalar(JsonElement e) {
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static String quoted(String s) {
        return "'" + s + "'";
    }

    /**
     * The line a token first appears on.
     *
     * <p>A parsed {@code JsonObject} carries no position, so the line is recovered by
     * searching the source text. It points at the right area rather than at an exact
     * token, which is enough for an editor to jump to.
     */
    static int lineOf(String raw, String needle) {
        if (raw == null || needle == null || needle.isEmpty()) {
            return 0;
        }
        int at = raw.indexOf(needle);
        if (at < 0) {
            return 0;
        }
        int line = 1;
        for (int i = 0; i < at; i++) {
            if (raw.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
