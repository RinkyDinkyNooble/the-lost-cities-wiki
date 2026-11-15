package com.rinkynooble.lostcitiesdevtool.schem;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cells in which two boxes of the same size differ.
 *
 * <p>What a person changed, and nothing else. A touch-up is a dozen cells of a
 * building of thousands, and the only way to find them used to be to rebuild what
 * the building was and compare cell by cell outside the game.
 *
 * <p>Two ways to compare a block entity. Two readings of the world are compared
 * whole. A file against the world is compared as "the world holds what the file
 * asks for": a file gives a chest its loot table and the game adds the rest, and a
 * command block arrives in the workshop with {@code auto} off by design.
 */
public final class Diff {

    /** State a block takes on by being used, not by being built. */
    private static final Set<String> USED = Set.of("open", "powered", "lit", "triggered");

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
    public record Cell(int x, int y, int z, String kind, String was, String now,
                       @Nullable CompoundTag wasTag, @Nullable CompoundTag nowTag,
                       @Nullable String sideEffect) {

        public JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("z", z);
            o.addProperty("kind", kind);
            o.addProperty("was", was);
            o.addProperty("now", now);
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

    /** The loot table a block entity's data names, or null. */
    @Nullable
    public static String lootTable(@Nullable CompoundTag tag) {
        return tag != null && tag.contains("LootTable", Tag.TAG_STRING)
                ? tag.getString("LootTable") : null;
    }

    /**
     * Every cell where {@code now} is not {@code was}, bottom layer first.
     *
     * @param fromFile {@code was} came from a file, so its block entity data is
     *                 what the file asks for and not everything the game keeps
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
                    boolean sameTag = sameTag(ta, tb, fromFile);
                    if (a == b && sameTag) {
                        continue;
                    }
                    String kind;
                    if (a.isAir()) {
                        kind = "added";
                    } else if (b.isAir()) {
                        kind = "removed";
                    } else if (a.getBlock() != b.getBlock()) {
                        kind = "block";
                    } else if (a != b) {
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
                    out.add(new Cell(x, y, z, kind, BlockStateParser.serialize(a),
                            BlockStateParser.serialize(b), ta, tb, sideEffect));
                }
            }
        }
        return out;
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
        return asked.isEmpty() || (now != null && NbtUtils.compareNbt(asked, now, true));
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
     * The changes as an object: how many, how many of each kind, and the cells.
     *
     * @param most the most cells to list. The counts are always of all of them
     */
    public static JsonObject summary(List<Cell> cells, int most) {
        Map<String, Integer> byKind = new LinkedHashMap<>();
        int sideEffects = 0;
        JsonArray list = new JsonArray();
        for (Cell cell : cells) {
            byKind.merge(cell.kind(), 1, Integer::sum);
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
        o.addProperty("listed", list.size());
        o.add("cells", list);
        return o;
    }
}
