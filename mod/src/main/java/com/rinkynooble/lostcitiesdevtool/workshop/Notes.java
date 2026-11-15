package com.rinkynooble.lostcitiesdevtool.workshop;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Words a person leaves on a block for whoever reads the build next.
 *
 * <p>A reviewer who wants "a stair here, set straight, not a corner" had only the
 * world to say it with, and said it with a command block holding no command, which
 * the reader had to be told about. A note is the words, kept with the place and
 * handed over wherever that place is read: {@code look}, {@code diff} and an
 * export's {@code changes.json}.
 *
 * <p>Kept in the world's folder, by dimension, so they travel with the world. A
 * note is on a position and not on a block: it stays when the block is changed,
 * which is usually what the note asked for.
 */
public final class Notes {

    private Notes() {
    }

    private static Path file(MinecraftServer server) {
        return Folders.world(server).resolve("notes.json");
    }

    private static JsonObject load(MinecraftServer server) throws IOException {
        Path file = file(server);
        if (!Files.isRegularFile(file)) {
            return new JsonObject();
        }
        try {
            return JsonParser.parseString(Files.readString(file,
                    StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException(file + " is not a JSON object: " + e.getMessage());
        }
    }

    private static void save(MinecraftServer server, JsonObject all)
            throws IOException {
        Path file = file(server);
        Files.createDirectories(file.getParent());
        Files.writeString(file, Json.PRETTY.toJson(all) + "\n", StandardCharsets.UTF_8);
    }

    private static JsonArray of(JsonObject all, ServerLevel level) {
        String dimension = String.valueOf(level.dimension().location());
        if (!all.has(dimension) || !all.get(dimension).isJsonArray()) {
            all.add(dimension, new JsonArray());
        }
        return all.getAsJsonArray(dimension);
    }

    private static boolean at(JsonObject note, BlockPos pos) {
        return note.get("x").getAsInt() == pos.getX()
                && note.get("y").getAsInt() == pos.getY()
                && note.get("z").getAsInt() == pos.getZ();
    }

    /** Leave a note on a position. One a position: a second replaces the first. */
    public static void put(MinecraftServer server, ServerLevel level, BlockPos pos,
                           String text) throws IOException {
        JsonObject all = load(server);
        JsonArray notes = of(all, level);
        remove(notes, pos);
        JsonObject note = new JsonObject();
        note.addProperty("x", pos.getX());
        note.addProperty("y", pos.getY());
        note.addProperty("z", pos.getZ());
        note.addProperty("text", text);
        notes.add(note);
        save(server, all);
    }

    private static boolean remove(JsonArray notes, BlockPos pos) {
        for (int i = 0; i < notes.size(); i++) {
            if (at(notes.get(i).getAsJsonObject(), pos)) {
                notes.remove(i);
                return true;
            }
        }
        return false;
    }

    /** Take the note off a position, and say whether there was one. */
    public static boolean remove(MinecraftServer server, ServerLevel level,
                                 BlockPos pos) throws IOException {
        JsonObject all = load(server);
        boolean had = remove(of(all, level), pos);
        if (had) {
            save(server, all);
        }
        return had;
    }

    /** Take every note off a dimension, and say how many there were. */
    public static int clear(MinecraftServer server, ServerLevel level)
            throws IOException {
        JsonObject all = load(server);
        int had = of(all, level).size();
        if (had > 0) {
            all.remove(String.valueOf(level.dimension().location()));
            save(server, all);
        }
        return had;
    }

    /** Every note in a dimension, at its place in the world. */
    public static JsonArray all(MinecraftServer server, ServerLevel level)
            throws IOException {
        return of(load(server), level);
    }

    /**
     * The notes inside a box, each at its place counted from the box's corner, with
     * the block that stands there now.
     */
    public static JsonArray inBox(MinecraftServer server, ServerLevel level,
                                  BlockPos min, int sizeX, int sizeY, int sizeZ)
            throws IOException {
        JsonArray out = new JsonArray();
        for (JsonElement e : all(server, level)) {
            JsonObject note = e.getAsJsonObject();
            int x = note.get("x").getAsInt() - min.getX();
            int y = note.get("y").getAsInt() - min.getY();
            int z = note.get("z").getAsInt() - min.getZ();
            if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
                continue;
            }
            JsonObject o = new JsonObject();
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("z", z);
            o.addProperty("text", note.get("text").getAsString());
            o.addProperty("block", String.valueOf(BuiltInRegistries.BLOCK.getKey(
                    level.getBlockState(min.offset(x, y, z)).getBlock())));
            out.add(o);
        }
        return out;
    }
}
