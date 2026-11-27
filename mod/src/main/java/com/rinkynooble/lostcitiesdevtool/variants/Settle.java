package com.rinkynooble.lostcitiesdevtool.variants;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Connection and shape states worked out again once a building's neighbours exist.
 *
 * <p>Lost Cities lays a part column by column into a chunk whose neighbours have not
 * been generated yet, so a pane or bar at a chunk's edge is joined against stone or
 * air, and a corner stair is shaped against the stairs laid before it. A part with
 * {@code "connections": "settle"} queues each such block here. Once the chunk and its
 * four neighbours are loaded, each queued block takes the state the game's own
 * {@code updateShape} gives it against what is really beside it, the same answer
 * whichever chunk generated first.
 *
 * <p>The queue is kept in the chunk's own saved data until it is done, so a world
 * pre-generated and restarted before anyone walks there still settles. An entry
 * leaves memory only once it is settled: Forge reports a chunk unloading before it
 * is saved, so dropping it there would lose it.
 */
public final class Settle {

    private static final String KEY = "lostcities_devtool_settle";
    /** Blocks settled a tick, across all levels. */
    private static final int BUDGET = 4096;

    private static final Map<ResourceKey<Level>, Map<Long, LongArrayList>> PENDING = new ConcurrentHashMap<>();

    private Settle() {
    }

    /** Whether a state is one this settles: panes, bars, fences, walls, stairs, or the tag. */
    public static boolean settles(BlockState s) {
        Block b = s.getBlock();
        return b instanceof CrossCollisionBlock || b instanceof WallBlock || b instanceof StairBlock
                || s.is(States.SETTLE);
    }

    public static void enqueue(ServerLevel level, BlockPos pos) {
        Map<Long, LongArrayList> byChunk = PENDING.computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>());
        LongArrayList list = byChunk.computeIfAbsent(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4),
                k -> new LongArrayList());
        synchronized (list) {
            list.add(pos.asLong());
        }
    }

    /**
     * Chunks that may have become ready: a chunk loaded at full status, and its four
     * neighbours. Only these are looked at, so a world with thousands of chunks
     * waiting for a neighbour costs nothing a tick.
     */
    private static final Map<ResourceKey<Level>, java.util.Set<Long>> CANDIDATES = new ConcurrentHashMap<>();

    /** A chunk reached full status: it and its neighbours may be ready now. */
    public static void loaded(Level level, ChunkPos cp) {
        Map<Long, LongArrayList> m = PENDING.get(level.dimension());
        if (m == null || m.isEmpty()) {
            return;
        }
        java.util.Set<Long> c = CANDIDATES.computeIfAbsent(level.dimension(), k -> ConcurrentHashMap.newKeySet());
        long[] around = {cp.toLong(), ChunkPos.asLong(cp.x - 1, cp.z), ChunkPos.asLong(cp.x + 1, cp.z),
                ChunkPos.asLong(cp.x, cp.z - 1), ChunkPos.asLong(cp.x, cp.z + 1)};
        for (long l : around) {
            if (m.containsKey(l)) {
                c.add(l);
            }
        }
    }

    public static void tick(MinecraftServer server) {
        int budget = BUDGET;
        for (Map.Entry<ResourceKey<Level>, java.util.Set<Long>> e : CANDIDATES.entrySet()) {
            ServerLevel level = server.getLevel(e.getKey());
            Map<Long, LongArrayList> pending = PENDING.get(e.getKey());
            if (level == null || pending == null) {
                e.getValue().clear();
                continue;
            }
            Iterator<Long> it = e.getValue().iterator();
            while (it.hasNext() && budget > 0) {
                long key = it.next();
                it.remove();
                ChunkPos cp = new ChunkPos(key);
                LongArrayList list = pending.get(key);
                if (list == null || !loaded(level, cp)) {
                    continue;
                }
                long[] positions;
                synchronized (list) {
                    positions = list.toLongArray();
                    list.clear();
                }
                pending.remove(key, list);
                BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
                for (long l : positions) {
                    p.set(l);
                    settle(level, p);
                }
                budget -= positions.length;
            }
        }
    }

    private static boolean loaded(ServerLevel level, ChunkPos cp) {
        var source = level.getChunkSource();
        return source.getChunkNow(cp.x, cp.z) != null
                && source.getChunkNow(cp.x - 1, cp.z) != null && source.getChunkNow(cp.x + 1, cp.z) != null
                && source.getChunkNow(cp.x, cp.z - 1) != null && source.getChunkNow(cp.x, cp.z + 1) != null;
    }

    static void settle(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        if (!settles(s)) {
            return;
        }
        BlockState t = Block.updateFromNeighbourShapes(s, level, pos);
        if (t != s) {
            // Clients told, no neighbour updates, no drops: the block is reshaped, not replaced.
            level.setBlock(pos, t, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    // ------------------------------------------------------------------ persistence

    public static void save(Level level, ChunkAccess chunk, CompoundTag data) {
        Map<Long, LongArrayList> m = PENDING.get(level.dimension());
        if (m == null) {
            return;
        }
        LongArrayList l = m.get(chunk.getPos().toLong());
        if (l == null) {
            return;
        }
        synchronized (l) {
            if (!l.isEmpty()) {
                data.put(KEY, new LongArrayTag(l.toLongArray()));
            }
        }
    }

    public static void load(Level level, ChunkAccess chunk, CompoundTag data) {
        if (!data.contains(KEY)) {
            return;
        }
        long[] a = data.getLongArray(KEY);
        if (a.length == 0) {
            return;
        }
        Map<Long, LongArrayList> m = PENDING.computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>());
        LongArrayList l = m.computeIfAbsent(chunk.getPos().toLong(), k -> new LongArrayList());
        synchronized (l) {
            // A chunk read twice must not queue twice.
            it.unimi.dsi.fastutil.longs.LongOpenHashSet have = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(l);
            for (long v : a) {
                if (have.add(v)) {
                    l.add(v);
                }
            }
        }
    }

    public static void clear() {
        PENDING.clear();
        CANDIDATES.clear();
    }
}
