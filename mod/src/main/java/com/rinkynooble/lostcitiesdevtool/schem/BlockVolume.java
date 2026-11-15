package com.rinkynooble.lostcitiesdevtool.schem;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.rinkynooble.lostcitiesdevtool.core.Building;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Clearable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A box of blocks held in memory: what was read off a plot or out of a file, on its
 * way to being a file or a plot.
 *
 * <p>Every way in (a schematic, a structure file, a text building, the world) and
 * every way out (the world, a schematic, text, a picture) meets here, so each is
 * written once and any of them reaches any other.
 */
public final class BlockVolume {

    /** No neighbour is told and no shape is recomputed: a pasted stair stays the stair it was. */
    private static final int PLACE_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /** The most cells one volume may hold: a ten chunk square, 160 blocks tall. */
    public static final int MAX_CELLS = 160 * 160 * 160;

    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;
    private final List<BlockState> palette = new ArrayList<>();
    private final Map<BlockState, Integer> index = new HashMap<>();
    private final int[] cells;
    /** A block entity's own data, by cell, with no position and no id in it. */
    private final Map<Integer, CompoundTag> tags = new HashMap<>();
    /** For a volume read from text: the properties each state was written with. */
    private final Map<BlockState, Set<String>> named = new HashMap<>();

    public BlockVolume(int sizeX, int sizeY, int sizeZ) {
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.cells = new int[sizeX * sizeY * sizeZ];
        palette.add(Blocks.AIR.defaultBlockState());
        index.put(palette.get(0), 0);
    }

    private int at(int x, int y, int z) {
        return x + z * sizeX + y * sizeX * sizeZ;
    }

    public BlockState get(int x, int y, int z) {
        return palette.get(cells[at(x, y, z)]);
    }

    public void set(int x, int y, int z, BlockState state, @Nullable CompoundTag tag) {
        Integer id = index.get(state);
        if (id == null) {
            id = palette.size();
            palette.add(state);
            index.put(state, id);
        }
        int cell = at(x, y, z);
        cells[cell] = id;
        if (tag != null && !tag.isEmpty()) {
            tags.put(cell, tag);
        } else {
            tags.remove(cell);
        }
    }

    /** How many cells hold something other than air. */
    public int solid() {
        int n = 0;
        for (int cell : cells) {
            if (!palette.get(cell).isAir()) {
                n++;
            }
        }
        return n;
    }

    /** How many layers up the highest block reaches, so 0 for an empty volume. */
    public int height() {
        for (int y = sizeY - 1; y >= 0; y--) {
            for (int i = y * sizeX * sizeZ; i < (y + 1) * sizeX * sizeZ; i++) {
                if (!palette.get(cells[i]).isAir()) {
                    return y + 1;
                }
            }
        }
        return 0;
    }

    public int blockEntities() {
        return tags.size();
    }

    /** Each block other than air and how many cells hold it, most first. */
    public Map<String, Integer> counts() {
        int[] used = new int[palette.size()];
        for (int cell : cells) {
            used[cell]++;
        }
        Map<String, Integer> byBlock = new HashMap<>();
        for (int i = 1; i < used.length; i++) {
            if (used[i] > 0 && !palette.get(i).isAir()) {
                byBlock.merge(String.valueOf(BuiltInRegistries.BLOCK.getKey(
                        palette.get(i).getBlock())), used[i], Integer::sum);
            }
        }
        Map<String, Integer> sorted = new LinkedHashMap<>();
        byBlock.entrySet().stream()
                .sorted((a, b) -> !a.getValue().equals(b.getValue())
                        ? Integer.compare(b.getValue(), a.getValue())
                        : a.getKey().compareTo(b.getKey()))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    // ----------------------------------------------------------------- the world

    /** Read a box of the world, block entities included. */
    public static BlockVolume capture(ServerLevel level, BlockPos min,
                                      int sizeX, int sizeY, int sizeZ) {
        BlockVolume out = new BlockVolume(sizeX, sizeY, sizeZ);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    pos.set(min.getX() + x, min.getY() + y, min.getZ() + z);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) {
                        continue;
                    }
                    CompoundTag tag = null;
                    if (state.hasBlockEntity()) {
                        BlockEntity entity = level.getBlockEntity(pos);
                        if (entity != null) {
                            tag = entity.saveWithoutMetadata();
                        }
                    }
                    out.set(x, y, z, state, tag);
                }
            }
        }
        return out;
    }

    /**
     * Write the whole box into the world, air included, and say how many blocks
     * that are not air went down.
     *
     * <p>A container being replaced is emptied first. Minecraft spills what a
     * container holds when its block changes, and a plot pasted over twice would be
     * ankle deep in the first paste's loot.
     *
     * <p>Anything that would run on its own arrives stilled, as an import's does:
     * a command block set to fire when it generates would fire in the workshop.
     */
    public int place(ServerLevel level, BlockPos origin) {
        int placed = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    pos.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    int cell = at(x, y, z);
                    BlockState state = palette.get(cells[cell]);
                    BlockState before = level.getBlockState(pos);
                    if (before.hasBlockEntity()) {
                        Clearable.tryClear(level.getBlockEntity(pos));
                    } else if (before.isAir() && state.isAir()) {
                        continue;
                    }
                    level.setBlock(pos, state, PLACE_FLAGS);
                    if (!state.isAir()) {
                        placed++;
                    }
                    CompoundTag tag = tags.get(cell);
                    BlockEntity entity = tag == null ? null : level.getBlockEntity(pos);
                    if (entity != null) {
                        CompoundTag full = tag.copy();
                        if (full.contains("auto")) {
                            full.putByte("auto", (byte) 0);
                        }
                        full.putInt("x", pos.getX());
                        full.putInt("y", pos.getY());
                        full.putInt("z", pos.getZ());
                        full.putString("id", String.valueOf(
                                BlockEntityType.getKey(entity.getType())));
                        entity.load(full);
                        entity.setChanged();
                    }
                }
            }
        }
        return placed;
    }

    // ---------------------------------------------------------------------- text

    /** The same blocks as a text building. */
    public Building toBuilding() {
        List<Building.Entry> entries = new ArrayList<>();
        entries.add(new Building.Entry(Building.AIR, null));
        Map<String, Integer> seen = new HashMap<>();
        int[] out = new int[cells.length];
        for (int i = 0; i < cells.length; i++) {
            BlockState state = palette.get(cells[i]);
            if (state.isAir()) {
                continue;
            }
            CompoundTag tag = tags.get(i);
            String block = BlockStateParser.serialize(state);
            String nbt = tag == null ? null : tag.toString();
            String key = nbt == null ? block : block + nbt;
            Integer id = seen.get(key);
            if (id == null) {
                id = entries.size();
                entries.add(new Building.Entry(block, nbt));
                seen.put(key, id);
            }
            out[i] = id;
        }
        return new Building(sizeX, sizeY, sizeZ, entries, out);
    }

    /**
     * A text building as blocks.
     *
     * @param unknown takes each block that is not one this game has, with how many
     *                cells asked for it. Those cells are left as air
     */
    public static BlockVolume of(Building building, HolderLookup<Block> blocks,
                                 Map<String, Integer> unknown) {
        BlockVolume out = new BlockVolume(building.sizeX, building.sizeY, building.sizeZ);
        BlockState[] states = new BlockState[building.palette.size()];
        CompoundTag[] nbt = new CompoundTag[building.palette.size()];
        for (int i = 1; i < states.length; i++) {
            Building.Entry entry = building.palette.get(i);
            try {
                BlockStateParser.BlockResult parsed = BlockStateParser.parseForBlock(
                        blocks, entry.block(), true);
                states[i] = parsed.blockState();
                Set<String> names = out.named.computeIfAbsent(states[i],
                        s -> new HashSet<>());
                parsed.properties().keySet().forEach(p -> names.add(p.getName()));
                nbt[i] = parsed.nbt();
                if (entry.nbt() != null) {
                    CompoundTag own = TagParser.parseTag(entry.nbt());
                    nbt[i] = nbt[i] == null ? own : nbt[i].merge(own);
                }
            } catch (CommandSyntaxException e) {
                states[i] = null;
            }
        }
        for (int y = 0; y < out.sizeY; y++) {
            for (int z = 0; z < out.sizeZ; z++) {
                for (int x = 0; x < out.sizeX; x++) {
                    int id = building.cells[out.at(x, y, z)];
                    if (id == 0) {
                        continue;
                    }
                    if (states[id] == null) {
                        unknown.merge(building.palette.get(id).block(), 1, Integer::sum);
                    } else {
                        out.set(x, y, z, states[id], nbt[id]);
                    }
                }
            }
        }
        return out;
    }

    /** The block lookup every reader of block names needs. */
    public static HolderLookup<Block> lookup(ServerLevel level) {
        return level.holderLookup(Registries.BLOCK);
    }

    /** The block entity data at a cell, or null. */
    @Nullable
    public CompoundTag tagAt(int x, int y, int z) {
        return tags.get(at(x, y, z));
    }

    /**
     * The properties a file's own text gave a state, or null where the volume was
     * not read from text and so says nothing of which were meant.
     *
     * <p>{@code oak_leaves[persistent=true]} names one property and the game has
     * three more on a leaf. The writer asked for a persistent leaf, not for one
     * seven blocks from a log, and a comparison that holds the world to the other
     * three reports every leaf of a tree as changed once the game has counted its
     * distance. Reported from a generated copy: 260 of 260.
     *
     * <p>A schematic and a structure file write every property of every state, so
     * for those this is null and the whole state is what was asked for.
     */
    @Nullable
    public Set<String> namedOf(BlockState state) {
        return named.isEmpty() ? null : named.getOrDefault(state, Set.of());
    }

    /** The layers from {@code fromY} to {@code toY}, both counted in, as a box. */
    public BlockVolume slice(int fromY, int toY) {
        BlockVolume out = new BlockVolume(sizeX, toY - fromY + 1, sizeZ);
        out.named.putAll(named);
        for (int y = fromY; y <= toY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    BlockState state = get(x, y, z);
                    if (!state.isAir()) {
                        out.set(x, y - fromY, z, state, tagAt(x, y, z));
                    }
                }
            }
        }
        return out;
    }

    /**
     * These blocks set down inside a larger empty box, the way a paste sets a file
     * down on a plot. What falls outside the box is left out.
     */
    public BlockVolume within(int boxX, int boxY, int boxZ, int offX, int offY,
                              int offZ) {
        BlockVolume out = new BlockVolume(boxX, boxY, boxZ);
        out.named.putAll(named);
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    BlockState state = get(x, y, z);
                    int ox = x + offX;
                    int oy = y + offY;
                    int oz = z + offZ;
                    if (state.isAir() || ox < 0 || oy < 0 || oz < 0 || ox >= boxX
                            || oy >= boxY || oz >= boxZ) {
                        continue;
                    }
                    out.set(ox, oy, oz, state, tagAt(x, y, z));
                }
            }
        }
        return out;
    }

    /**
     * How many command blocks stand in the box.
     *
     * <p>A building that finishes itself with command blocks is not finished until
     * they have run, and a generated copy read before its chunk ticked still holds
     * them. This is the number that tells the two apart.
     */
    public int commandBlocks() {
        int n = 0;
        for (int cell : cells) {
            if (palette.get(cell).getBlock()
                    instanceof net.minecraft.world.level.block.CommandBlock) {
                n++;
            }
        }
        return n;
    }

    /**
     * How many of those command blocks have run at least once.
     *
     * <p>A count of command blocks alone cannot tell a copy that has not ticked yet
     * from one whose commands ran and left the block standing, or could not do what
     * they say. The game writes {@code LastExecution} into a command block the
     * first time it fires, whatever came of the command.
     */
    public int commandBlocksRun() {
        int n = 0;
        for (Map.Entry<Integer, CompoundTag> e : tags.entrySet()) {
            if (palette.get(cells[e.getKey()]).getBlock()
                    instanceof net.minecraft.world.level.block.CommandBlock
                    && e.getValue().contains("LastExecution")) {
                n++;
            }
        }
        return n;
    }
}
