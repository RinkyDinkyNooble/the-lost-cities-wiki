package com.rinkynooble.lostcitiesdevtool.schem;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The cells in which two boxes of the same size differ.
 *
 * <p>What a person changed, and nothing else. A touch-up is a dozen cells of a
 * building of thousands, and the only way to find them used to be to rebuild what
 * the building was and compare cell by cell outside the game.
 *
 * <p>Two ways to compare. Two readings of the world are compared whole. A file
 * against the world is compared as "the world holds what the file asks for": a
 * state matches in the properties the file's text named, a block entity in the
 * keys the file gave it, and a number by its value whatever width it was written
 * in. The game adds to all three. A leaf counts its distance from a log, a pane
 * joins its neighbour, a chest gains keys of its own, and a file written as JSON
 * has no way to say a byte.
 */
public final class Diff {

    /** State a block takes on by being used, not by being built. */
    private static final Set<String> USED = Set.of("open", "powered", "lit", "triggered");

    /** The layers to a level, for counting changes by level. */
    private static final int STRIDE = 6;

    private Diff() {
    }

    /**
     * One cell that differs.
     *
     * @param kind       {@code added}, {@code removed}, {@code block}, {@code state}
     *                   or {@code tag}: the least thing that changed
     * @param sideEffect {@code opened} for a container that lost its loot table,
     *                   {@code toggled} for a door, a lamp or a lever that was only
     *                   used, or null for a change somebody built
     */
    public record Cell(int x, int y, int z, String kind, BlockState a, BlockState b,
                       @Nullable CompoundTag wasTag, @Nullable CompoundTag nowTag,
                       @Nullable String sideEffect) {

        public String was() {
            return BlockStateParser.serialize(a);
        }

        public String now() {
            return BlockStateParser.serialize(b);
        }

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("z", z);
            o.addProperty("kind", kind);
            o.addProperty("was", was());
            o.addProperty("now", now());
            if (a.getBlock() == b.getBlock() && a != b) {
                // Which properties, so that nobody has to take two states apart
                // to find the one word that differs.
                JsonObject properties = new JsonObject();
                for (Property<?> property : a.getProperties()) {
                    if (!a.getValue(property).equals(b.getValue(property))) {
                        JsonArray pair = new JsonArray();
                        pair.add(value(a, property));
                        pair.add(value(b, property));
                        properties.add(property.getName(), pair);
                    }
                }
                o.add("properties", properties);
            }
            if (kind.equals("tag") || (wasTag == null) != (nowTag == null)
                    || (wasTag != null && !wasTag.equals(nowTag))) {
                if (wasTag != null) {
                    o.addProperty("wasTag", wasTag.toString());
                }
                if (nowTag != null) {
                    o.addProperty("nowTag", nowTag.toString());
                }
            }
            String wasLoot = lootTable(wasTag);
            String nowLoot = lootTable(nowTag);
            if (wasLoot != null) {
                o.addProperty("wasLootTable", wasLoot);
            }
            if (nowLoot != null) {
                o.addProperty("nowLootTable", nowLoot);
            }
            if (sideEffect != null) {
                o.addProperty("sideEffect", sideEffect);
            }
            return o;
        }
    }

    private static <T extends Comparable<T>> String value(BlockState state,
                                                          Property<T> property) {
        return property.getName(state.getValue(property));
    }

    /** The loot table a block entity's data names, or null. */
    @Nullable
    public static String lootTable(@Nullable CompoundTag tag) {
        return tag != null && tag.contains("LootTable", Tag.TAG_STRING)
                ? tag.getString("LootTable") : null;
    }

    /**
     * Every cell where {@code now} is not {@code was}, bottom layer first.
     *
     * @param fromFile {@code was} came from a file, so it is what the file asks for
     *                 and not everything the game keeps
     */
    public static List<Cell> between(BlockVolume was, BlockVolume now, boolean fromFile) {
        List<Cell> out = new ArrayList<>();
        for (int y = 0; y < was.sizeY; y++) {
            for (int z = 0; z < was.sizeZ; z++) {
                for (int x = 0; x < was.sizeX; x++) {
                    BlockState a = was.get(x, y, z);
                    BlockState b = now.get(x, y, z);
                    CompoundTag ta = was.tagAt(x, y, z);
                    CompoundTag tb = now.tagAt(x, y, z);
                    boolean sameState = a == b
                            || (fromFile && asAsked(a, b, was.namedOf(a)));
                    boolean sameTag = sameTag(ta, tb, fromFile);
                    if (sameState && sameTag) {
                        continue;
                    }
                    String kind;
                    if (a.isAir()) {
                        kind = "added";
                    } else if (b.isAir()) {
                        kind = "removed";
                    } else if (a.getBlock() != b.getBlock()) {
                        kind = "block";
                    } else if (!sameState) {
                        kind = "state";
                    } else {
                        kind = "tag";
                    }
                    String sideEffect = null;
                    if (a.getBlock() == b.getBlock() && lootTable(ta) != null
                            && lootTable(tb) == null) {
                        sideEffect = "opened";
                    } else if (kind.equals("state") && sameTag && onlyUsed(a, b)) {
                        sideEffect = "toggled";
                    }
                    out.add(new Cell(x, y, z, kind, a, b, ta, tb, sideEffect));
                }
            }
        }
        return out;
    }

    /**
     * Whether the world's state is the block a file asked for, in every property
     * the file named.
     *
     * @param named the properties the file's text gave this state, or null for a
     *              file that writes every property, where nothing short of the
     *              same state will do
     */
    private static boolean asAsked(BlockState asked, BlockState stands,
                                   @Nullable Set<String> named) {
        if (named == null || asked.getBlock() != stands.getBlock()) {
            return false;
        }
        for (Property<?> property : asked.getProperties()) {
            if (named.contains(property.getName())
                    && !asked.getValue(property).equals(stands.getValue(property))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameTag(@Nullable CompoundTag was, @Nullable CompoundTag now,
                                   boolean fromFile) {
        if (!fromFile) {
            return was == null ? now == null : was.equals(now);
        }
        if (was == null) {
            return true;
        }
        CompoundTag asked = was.copy();
        asked.remove("auto");
        return asked.isEmpty() || (now != null && holds(now, asked));
    }

    /**
     * Whether a tag holds everything another asks for.
     *
     * <p>Every key asked for is there, with a value that holds what was asked of
     * it. A number is compared by its value: {@code 1} in a file written as JSON
     * and {@code 1b} in the game are the same answer to "is it on", and comparing
     * their types reported every command block of a building as changed. A list
     * has to be the same length, entry for entry.
     */
    static boolean holds(Tag stands, Tag asked) {
        if (asked instanceof NumericTag wanted) {
            return stands instanceof NumericTag here
                    && here.getAsDouble() == wanted.getAsDouble();
        }
        if (asked instanceof CompoundTag wanted) {
            if (!(stands instanceof CompoundTag here)) {
                return false;
            }
            for (String key : wanted.getAllKeys()) {
                Tag inner = here.get(key);
                if (inner == null || !holds(inner, wanted.get(key))) {
                    return false;
                }
            }
            return true;
        }
        if (asked instanceof CollectionTag<?> wanted) {
            if (!(stands instanceof CollectionTag<?> here)
                    || here.size() != wanted.size()) {
                return false;
            }
            for (int i = 0; i < wanted.size(); i++) {
                if (!holds(here.get(i), wanted.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return asked.equals(stands);
    }

    /** Whether two states of one block differ only in what using it changes. */
    private static boolean onlyUsed(BlockState a, BlockState b) {
        for (Property<?> property : a.getProperties()) {
            if (!a.getValue(property).equals(b.getValue(property))
                    && !USED.contains(property.getName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * The changes as an object: how many, how many of each kind and on each level,
     * and the cells.
     *
     * @param most the most cells to list. The counts are always of all of them
     */
    public static JsonObject summary(List<Cell> cells, int most) {
        Map<String, Integer> byKind = new LinkedHashMap<>();
        Map<Integer, Integer> byLevel = new TreeMap<>();
        int sideEffects = 0;
        JsonArray list = new JsonArray();
        for (Cell cell : cells) {
            byKind.merge(cell.kind(), 1, Integer::sum);
            byLevel.merge(cell.y() / STRIDE, 1, Integer::sum);
            if (cell.sideEffect() != null) {
                sideEffects++;
            }
            if (list.size() < most) {
                list.add(cell.json());
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("changed", cells.size());
        o.addProperty("sideEffects", sideEffects);
        JsonObject kinds = new JsonObject();
        byKind.forEach(kinds::addProperty);
        o.add("byKind", kinds);
        // A touch-up of one storey and a touch-up of the whole building ask for
        // different work, and this is the first thing that tells them apart.
        JsonObject levels = new JsonObject();
        byLevel.forEach((level, n) -> levels.addProperty(String.valueOf(level), n));
        o.add("byLevel", levels);
        o.addProperty("listed", list.size());
        o.add("cells", list);
        return o;
    }
}
