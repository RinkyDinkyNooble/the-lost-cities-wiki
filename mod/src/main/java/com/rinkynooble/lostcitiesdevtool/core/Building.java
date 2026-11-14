package com.rinkynooble.lostcitiesdevtool.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A box of blocks as text: a palette of characters and the layers drawn with them.
 *
 * <p>The form a program reads a plot in and writes a building in. A schematic is
 * compressed binary and a region file knows nothing of plots; this is the same
 * blocks as rows of characters, bottom layer first, each layer its rows from north
 * to south and each row its blocks from west to east, so a layer reads as a floor
 * plan with north at the top.
 *
 * <pre>
 * {
 *   "format": "lcdev-building",
 *   "size": [3, 2, 2],
 *   "palette": {".": "minecraft:air", "#": "minecraft:stone_bricks",
 *               "c": {"block": "minecraft:chest[facing=north]", "nbt": "{...}"}},
 *   "layers": [["###", "#c#"], 0]
 * }
 * </pre>
 *
 * <p>A layer written as a number is the layer of that index again, counted from 0.
 * Walls repeat, and a program that has to write the same sixteen rows five times
 * gets one of them wrong.
 *
 * <p><b>Read strictly, and every refusal says where.</b> A row one character short
 * shifts nothing here, it is refused with its layer and row, because the writer is
 * a program that will correct exactly what it is told and nothing else.
 *
 * <p>No Minecraft type: a block is the text a command would take, and its NBT is
 * the text NBT is written as. What turns either into a block is outside this class.
 */
public final class Building {

    public static final String FORMAT = "lcdev-building";

    /** The block every missing character and every empty cell is. */
    public static final String AIR = "minecraft:air";

    /**
     * The characters given out when writing, most used block first. The first is
     * for air. Past the end of it the characters continue from U+00A1.
     */
    private static final String POOL = ".#abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRS"
            + "TUVWXYZ0123456789@%&*+=~^:;!?$/<>()[]{}|";

    /** One palette entry: a block state as text, and the NBT it carries, or null. */
    public record Entry(String block, @Nullable String nbt) {
    }

    /** Why a building could not be read, said the way its writer can act on. */
    public static final class Malformed extends Exception {
        public Malformed(String message) {
            super(message);
        }
    }

    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;
    /** Index 0 is always air. */
    public final List<Entry> palette;
    /** The palette index of each cell, at {@code x + z * sizeX + y * sizeX * sizeZ}. */
    public final int[] cells;

    public Building(int sizeX, int sizeY, int sizeZ, List<Entry> palette, int[] cells) {
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = palette;
        this.cells = cells;
    }

    // ---------------------------------------------------------------------- read

    public static Building parse(JsonObject o) throws Malformed {
        if (!o.has("layers") || !o.get("layers").isJsonArray()
                || o.getAsJsonArray("layers").isEmpty()) {
            throw new Malformed("no 'layers'. It is a list of layers, bottom first, "
                    + "each a list of rows");
        }
        if (!o.has("palette") || !o.get("palette").isJsonObject()) {
            throw new Malformed("no 'palette'. It is an object from one character "
                    + "to a block, as in {\"#\": \"minecraft:stone\"}");
        }

        List<Entry> palette = new ArrayList<>();
        palette.add(new Entry(AIR, null));
        Map<Character, Integer> index = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("palette").entrySet()) {
            String key = e.getKey();
            if (key.length() != 1) {
                throw new Malformed("palette key \"" + key + "\" is " + key.length()
                        + " characters. A key is one character");
            }
            Entry entry = entry(key, e.getValue());
            if (entry.block().equals(AIR) && entry.nbt() == null) {
                index.put(key.charAt(0), 0);
            } else {
                index.put(key.charAt(0), palette.size());
                palette.add(entry);
            }
        }
        // The two characters a writer reaches for to mean nothing. Only where the
        // palette does not say otherwise.
        index.putIfAbsent('.', 0);
        index.putIfAbsent(' ', 0);

        JsonArray layers = o.getAsJsonArray("layers");
        List<String[]> rows = new ArrayList<>();
        int sizeX = -1;
        int sizeZ = -1;
        for (int y = 0; y < layers.size(); y++) {
            JsonElement layer = layers.get(y);
            if (layer.isJsonPrimitive() && layer.getAsJsonPrimitive().isNumber()) {
                int same = layer.getAsInt();
                if (same < 0 || same >= y) {
                    throw new Malformed("layer " + y + " is the number " + same
                            + ", which has to name an earlier layer, 0 to " + (y - 1));
                }
                rows.add(rows.get(same));
                continue;
            }
            if (!layer.isJsonArray()) {
                throw new Malformed("layer " + y + " is neither a list of rows nor "
                        + "the number of an earlier layer");
            }
            JsonArray list = layer.getAsJsonArray();
            if (sizeZ < 0) {
                sizeZ = list.size();
            } else if (list.size() != sizeZ) {
                throw new Malformed("layer " + y + " has " + list.size()
                        + " rows, and the layers before it have " + sizeZ);
            }
            String[] these = new String[list.size()];
            for (int z = 0; z < these.length; z++) {
                JsonElement row = list.get(z);
                if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) {
                    throw new Malformed("layer " + y + " row " + z + " is not text");
                }
                these[z] = row.getAsString();
                if (sizeX < 0) {
                    sizeX = these[z].length();
                } else if (these[z].length() != sizeX) {
                    throw new Malformed("layer " + y + " row " + z + " is "
                            + these[z].length() + " characters, and the rows before "
                            + "it are " + sizeX);
                }
            }
            rows.add(these);
        }
        if (sizeX <= 0 || sizeZ <= 0) {
            throw new Malformed("the first layer holds no blocks");
        }
        int sizeY = rows.size();
        if (o.has("size")) {
            List<Integer> size = Json.ints(o, "size");
            if (size.size() != 3 || size.get(0) != sizeX || size.get(1) != sizeY
                    || size.get(2) != sizeZ) {
                throw new Malformed("'size' is " + o.get("size") + " and the layers "
                        + "are [" + sizeX + ", " + sizeY + ", " + sizeZ + "], as "
                        + "[x, y, z]: row length, layer count, rows to a layer");
            }
        }

        int[] cells = new int[sizeX * sizeY * sizeZ];
        for (int y = 0; y < sizeY; y++) {
            String[] layer = rows.get(y);
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    char c = layer[z].charAt(x);
                    Integer at = index.get(c);
                    if (at == null) {
                        throw new Malformed("layer " + y + " row " + z + " column "
                                + x + " is '" + c + "', which the palette does not "
                                + "have");
                    }
                    cells[x + z * sizeX + y * sizeX * sizeZ] = at;
                }
            }
        }
        return new Building(sizeX, sizeY, sizeZ, palette, cells);
    }

    private static Entry entry(String key, JsonElement value) throws Malformed {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return new Entry(value.getAsString(), null);
        }
        if (value.isJsonObject() && value.getAsJsonObject().has("block")) {
            JsonObject o = value.getAsJsonObject();
            String nbt = Json.string(o, "nbt", null);
            return new Entry(Json.string(o, "block", AIR), nbt);
        }
        throw new Malformed("palette entry \"" + key + "\" is neither a block as text "
                + "nor an object with a 'block'");
    }

    // --------------------------------------------------------------------- write

    /**
     * The building as an object to write.
     *
     * <p>Characters are given out by how many cells use each block, most first, so
     * the walls of a building are the plain characters and the one lectern is the
     * odd one. Ties go to whichever appears first, which keeps two writes of one
     * building identical. A layer equal to an earlier one is written as that
     * layer's number.
     *
     * <p>{@code counts} is beside the palette, not inside it, so the palette stays
     * the shape {@link #parse} reads.
     */
    public JsonObject toJson() {
        int[] used = new int[palette.size()];
        int[] first = new int[palette.size()];
        Arrays.fill(first, Integer.MAX_VALUE);
        for (int i = 0; i < cells.length; i++) {
            used[cells[i]]++;
            first[cells[i]] = Math.min(first[cells[i]], i);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 1; i < palette.size(); i++) {
            if (used[i] > 0) {
                order.add(i);
            }
        }
        order.sort((a, b) -> used[a] != used[b] ? Integer.compare(used[b], used[a])
                : Integer.compare(first[a], first[b]));

        char[] chars = new char[palette.size()];
        chars[0] = POOL.charAt(0);
        JsonObject paletteOut = new JsonObject();
        JsonObject counts = new JsonObject();
        paletteOut.addProperty(String.valueOf(chars[0]), AIR);
        for (int n = 0; n < order.size(); n++) {
            int i = order.get(n);
            chars[i] = character(n + 1);
            Entry entry = palette.get(i);
            if (entry.nbt() == null) {
                paletteOut.addProperty(String.valueOf(chars[i]), entry.block());
            } else {
                JsonObject withTag = new JsonObject();
                withTag.addProperty("block", entry.block());
                withTag.addProperty("nbt", entry.nbt());
                paletteOut.add(String.valueOf(chars[i]), withTag);
            }
            counts.addProperty(String.valueOf(chars[i]), used[i]);
        }

        JsonArray layers = new JsonArray();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int y = 0; y < sizeY; y++) {
            JsonArray rows = new JsonArray();
            StringBuilder whole = new StringBuilder();
            for (int z = 0; z < sizeZ; z++) {
                StringBuilder row = new StringBuilder(sizeX);
                for (int x = 0; x < sizeX; x++) {
                    row.append(chars[cells[x + z * sizeX + y * sizeX * sizeZ]]);
                }
                rows.add(row.toString());
                whole.append(row).append('\n');
            }
            Integer same = seen.putIfAbsent(whole.toString(), y);
            if (same == null) {
                layers.add(rows);
            } else {
                layers.add(same);
            }
        }

        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        JsonArray size = new JsonArray();
        size.add(sizeX);
        size.add(sizeY);
        size.add(sizeZ);
        o.add("size", size);
        o.add("palette", paletteOut);
        o.add("counts", counts);
        o.add("layers", layers);
        return o;
    }

    /** The character for the nth block, counting air as 0. */
    static char character(int n) {
        if (n < POOL.length()) {
            return POOL.charAt(n);
        }
        // Latin-1 letters and symbols onward: printable, one UTF-16 unit each, and
        // far more of them than a building has blocks.
        return (char) (0x00A1 + (n - POOL.length()));
    }
}
