package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.variants.GenContext;
import com.rinkynooble.lostcitiesdevtool.variants.Scattering;
import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;

import javax.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * {@code /lcdev census [radius] [centre=x,z] [cells]}: every building and
 * multibuilding over a square of chunks, from Lost Cities' plan, with no block
 * generated.
 *
 * <p>For each group (a building with all its rotations and skins, or several ids
 * sharing a {@code group} key): its chunks, its instances, its share of the
 * building chunks, and the rotations and skins its instances took. Then how often
 * two side-by-side chunks hold the same group, overall and by city style, which is
 * the number {@code "selection": "norepeat"} exists to bring down. Two chunks of one
 * multibuilding are one building, and are not counted as a pair.
 */
public final class CensusCommand {

    private static final int RADIUS = 8;

    private CensusCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("census")
                        .requires(s -> s.hasPermission(2))
                        .executes(ctx -> census(ctx, RADIUS, ""))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(0, 64))
                                .executes(ctx -> census(ctx, IntegerArgumentType.getInteger(ctx, "radius"), ""))
                                .then(Commands.argument("words", StringArgumentType.greedyString())
                                        .executes(ctx -> census(ctx, IntegerArgumentType.getInteger(ctx, "radius"),
                                                StringArgumentType.getString(ctx, "words")))))));
    }

    /**
     * Each chunk of a rectangle that Lost Cities planned a building or a scattered unit
     * on: the building (or the multibuilding it is part of, or the scattered file that
     * placed it), its turn and its skin. Empty outside a Lost Cities dimension. For
     * {@code look} over generated chunks.
     */
    public static JsonArray plans(ServerLevel level, int x0, int z0, int x1, int z1) {
        JsonArray out = new JsonArray();
        IDimensionInfo provider;
        try {
            provider = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        } catch (RuntimeException e) {
            return out;
        }
        if (provider == null || (long) (x1 - x0 + 1) * (z1 - z0 + 1) > 400) {
            return out;
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                BuildingInfo info;
                try {
                    info = BuildingInfo.getBuildingInfo(new ChunkCoord(provider.getType(), x, z), provider);
                } catch (RuntimeException e) {
                    continue;
                }
                if (!info.hasBuilding || info.buildingType == null) {
                    JsonObject unit = scattered(provider, info);
                    if (unit != null) {
                        out.add(unit);
                    }
                    continue;
                }
                boolean multi = info.multiBuilding != null && info.multiBuildingPos.isMulti();
                GenContext.Instance inst = GenContext.instance(info);
                JsonObject o = new JsonObject();
                o.addProperty("x", x);
                o.addProperty("z", z);
                o.addProperty("id", multi ? Variants.multiId(info.multiBuilding) : info.buildingType.getId().toString());
                if (multi) {
                    o.addProperty("building", info.buildingType.getId().toString());
                }
                o.addProperty("rotation", inst.quarters() * 90);
                if (inst.skin() != null) {
                    o.addProperty("skin", inst.skin());
                }
                out.add(o);
            }
        }
        return out;
    }

    /** The scattered unit on a chunk as {@link #plans} gives it, or null. */
    @Nullable
    private static JsonObject scattered(IDimensionInfo provider, BuildingInfo info) {
        Scattering.Unit unit;
        try {
            unit = Scattering.at(provider, info);
        } catch (RuntimeException e) {
            return null;
        }
        if (unit == null) {
            return null;
        }
        JsonObject o = new JsonObject();
        o.addProperty("x", info.coord.chunkX());
        o.addProperty("z", info.coord.chunkZ());
        o.addProperty("id", unit.scattered());
        o.addProperty("scattered", true);
        if (unit.multi() != null) {
            o.addProperty("multibuilding", unit.multi());
        }
        o.addProperty("building", unit.building());
        o.addProperty("nearhighway", unit.highway());
        o.addProperty("rotation", unit.instance().quarters() * 90);
        if (unit.instance().skin() != null) {
            o.addProperty("skin", unit.instance().skin());
        }
        return o;
    }

    private static int census(CommandContext<CommandSourceStack> ctx, int radius, String words) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "census", () -> census(source, radius, words));
    }

    /** One chunk as the plan has it. */
    private record Cell(int x, int z, String id, String group, boolean multi, int originX, int originZ,
                        int degrees, String skin, String style) {
        String instance() {
            return id + "@" + originX + "," + originZ;
        }
    }

    private static final class Tally {
        int chunks;
        final java.util.Set<String> instances = new java.util.LinkedHashSet<>();
        final java.util.Set<String> ids = new java.util.TreeSet<>();
        final Map<Integer, Integer> rotations = new TreeMap<>();
        final Map<String, Integer> skins = new TreeMap<>();
    }

    private static int census(CommandSourceStack source, int radius, String words) {
        ServerLevel level = source.getLevel();
        IDimensionInfo provider = Registration.LOSTCITY_FEATURE.get().getDimensionInfo((WorldGenLevel) level);
        if (provider == null) {
            Chat.fail(source, "No Lost Cities profile is attached to this dimension",
                    String.valueOf(level.dimension().location()),
                    "Run it in a dimension Lost Cities generates, as in /execute in "
                            + "lostcities:lostcity run lcdev census");
            return 0;
        }
        ChunkPos centre = new ChunkPos(BlockPos.containing(source.getPosition()));
        boolean cells = false;
        for (String word : words.trim().split("\\s+")) {
            if (word.equals("cells")) {
                cells = true;
            } else if (word.startsWith("centre=")) {
                try {
                    String[] at = word.substring(7).split(",");
                    centre = new ChunkPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]));
                } catch (RuntimeException e) {
                    Chat.fail(source, "That centre is not two chunk numbers", word,
                            "A chunk's x and z, as in centre=40,-12");
                    return 0;
                }
            } else if (!word.isEmpty()) {
                Chat.fail(source, "Not a census word", word, "cells, or centre=x,z");
                return 0;
            }
        }

        int side = 2 * radius + 1;
        Cell[][] grid = new Cell[side][side];
        int faults = 0;
        for (int i = 0; i < side; i++) {
            for (int j = 0; j < side; j++) {
                int cx = centre.x - radius + i;
                int cz = centre.z - radius + j;
                BuildingInfo info;
                try {
                    info = BuildingInfo.getBuildingInfo(new ChunkCoord(provider.getType(), cx, cz), provider);
                } catch (RuntimeException e) {
                    faults++;
                    continue;
                }
                if (!info.hasBuilding || info.buildingType == null) {
                    continue;
                }
                boolean multi = info.multiBuilding != null && info.multiBuildingPos.isMulti();
                String id = multi ? Variants.multiId(info.multiBuilding) : info.buildingType.getId().toString();
                String group = multi ? Variants.multiGroup(id) : Variants.buildingGroup(id);
                GenContext.Instance inst = GenContext.instance(info);
                String style = info.getCityStyle() == null ? "?" : info.getCityStyle().getId().toString();
                grid[i][j] = new Cell(cx, cz, id, group, multi, inst.originX(), inst.originZ(),
                        inst.quarters() * 90, inst.skin() == null ? "-" : inst.skin(), style);
            }
        }

        Map<String, Tally> groups = new LinkedHashMap<>();
        Map<String, int[]> styles = new TreeMap<>();
        int built = 0;
        int pairs = 0;
        int same = 0;
        for (int i = 0; i < side; i++) {
            for (int j = 0; j < side; j++) {
                Cell c = grid[i][j];
                if (c == null) {
                    continue;
                }
                built++;
                Tally t = groups.computeIfAbsent(c.group, k -> new Tally());
                t.chunks++;
                t.ids.add(c.id);
                if (t.instances.add(c.instance())) {
                    t.rotations.merge(c.degrees, 1, Integer::sum);
                    t.skins.merge(c.skin, 1, Integer::sum);
                }
                int[] s = styles.computeIfAbsent(c.style, k -> new int[3]);
                s[0]++;
                for (Cell n : new Cell[]{i + 1 < side ? grid[i + 1][j] : null, j + 1 < side ? grid[i][j + 1] : null}) {
                    if (n == null || n.instance().equals(c.instance())) {
                        continue;
                    }
                    pairs++;
                    s[1]++;
                    if (n.group.equals(c.group)) {
                        same++;
                        s[2]++;
                    }
                }
            }
        }

        double rate = pairs == 0 ? 0 : same / (double) pairs;
        final int buildings = built;
        Chat.header(source, String.format("Census of %d by %d chunks round %d, %d: %d building chunks, "
                        + "%d groups; %d of %d side-by-side pairs hold the same group (%.1f%%)",
                side, side, centre.x, centre.z, built, groups.size(), same, pairs, 100 * rate));
        groups.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue().chunks, a.getValue().chunks))
                .limit(40)
                .forEach(e -> Chat.kv(source, e.getKey(), String.format("%d chunks, %d instances, %.1f%%; turns %s; skins %s",
                        e.getValue().chunks, e.getValue().instances.size(),
                        buildings == 0 ? 0 : 100.0 * e.getValue().chunks / buildings, e.getValue().rotations,
                        e.getValue().skins)));
        if (Reply.capturing()) {
            Reply.data("centreChunkX", centre.x);
            Reply.data("centreChunkZ", centre.z);
            Reply.data("radius", radius);
            Reply.data("buildingChunks", built);
            Reply.data("planFaults", faults);
            Reply.data("pairs", pairs);
            Reply.data("samePairs", same);
            Reply.data("sameRate", rate);
            JsonArray out = new JsonArray();
            for (Map.Entry<String, Tally> e : groups.entrySet()) {
                JsonObject o = new JsonObject();
                o.addProperty("group", e.getKey());
                JsonArray ids = new JsonArray();
                e.getValue().ids.forEach(ids::add);
                o.add("ids", ids);
                o.addProperty("chunks", e.getValue().chunks);
                o.addProperty("instances", e.getValue().instances.size());
                o.addProperty("share", built == 0 ? 0 : e.getValue().chunks / (double) built);
                JsonObject rot = new JsonObject();
                e.getValue().rotations.forEach((k, v) -> rot.addProperty(String.valueOf(k), v));
                o.add("rotations", rot);
                JsonObject sk = new JsonObject();
                e.getValue().skins.forEach(sk::addProperty);
                o.add("skins", sk);
                out.add(o);
            }
            Reply.data("groups", out);
            JsonObject byStyle = new JsonObject();
            styles.forEach((k, v) -> {
                JsonObject o = new JsonObject();
                o.addProperty("buildingChunks", v[0]);
                o.addProperty("pairs", v[1]);
                o.addProperty("samePairs", v[2]);
                byStyle.add(k, o);
            });
            Reply.data("byStyle", byStyle);
            if (cells) {
                JsonArray list = new JsonArray();
                for (Cell[] row : grid) {
                    for (Cell c : row) {
                        if (c == null) {
                            continue;
                        }
                        JsonObject o = new JsonObject();
                        o.addProperty("x", c.x);
                        o.addProperty("z", c.z);
                        o.addProperty("id", c.id);
                        o.addProperty("group", c.group);
                        o.addProperty("multi", c.multi);
                        o.addProperty("originX", c.originX);
                        o.addProperty("originZ", c.originZ);
                        o.addProperty("rotation", c.degrees);
                        o.addProperty("skin", c.skin);
                        list.add(o);
                    }
                }
                Reply.data("cells", list);
            }
        }
        return 1;
    }
}
