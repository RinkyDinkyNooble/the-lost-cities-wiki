package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.diagnostics.FaultReport;
import com.rinkynooble.lostcitiesdevtool.schem.BlockVolume;
import mcjty.lostcities.api.ILostChunkInfo;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.BuildingPart;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code /lcdev verify}: what Lost Cities made of a pack, over a square of chunks.
 *
 * <p>The question after an export is whether the buildings in it generate, and
 * until now the answer was a person walking the city. This asks the generator
 * itself, in two passes.
 *
 * <p><b>The plan, for every chunk of the square.</b> Lost Cities decides what a
 * chunk holds before it places a block, and will say what it decided without
 * generating anything, so a few hundred chunks cost little. That gives how often
 * each building was chosen and which were never chosen.
 *
 * <p><b>The blocks, for one of each.</b> The first chunk each building was chosen
 * for is generated, which is where a fault that the plan cannot see shows up: a
 * palette character that resolves to nothing only throws when the part is placed.
 * Each of those comes back with a box to {@code look} at.
 */
public final class VerifyCommand {

    /** Chunks either side of the caller's, unless asked otherwise: 17 by 17. */
    private static final int RADIUS = 8;

    /** How many chunks one run will generate, whatever it finds. */
    private static final int MAX_GENERATED = 64;

    /** Room above a building's last floor for whatever its top part adds. */
    private static final int TOP_ROOM = 12;

    private VerifyCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("verify")
                        .requires(s -> s.hasPermission(2))
                        .executes(ctx -> verify(ctx, RADIUS, ""))
                        .then(Commands.argument("radius",
                                        IntegerArgumentType.integer(0, 32))
                                .executes(ctx -> verify(ctx,
                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                        ""))
                                .then(Commands.argument("namespaces",
                                                StringArgumentType.greedyString())
                                        .executes(ctx -> verify(ctx,
                                                IntegerArgumentType.getInteger(ctx,
                                                        "radius"),
                                                StringArgumentType.getString(ctx,
                                                        "namespaces")))))));
    }

    /** One building, or one multibuilding, as the square holds it. */
    private static final class Seen {
        int chunks;
        final List<JsonObject> samples = new ArrayList<>();
    }

    private static int verify(CommandContext<CommandSourceStack> ctx, int radius,
                              String namespaces) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "verify",
                () -> verify(source, radius, namespaces));
    }

    private static int verify(CommandSourceStack source, int radius, String namespaces) {
        ServerLevel level = source.getLevel();
        IDimensionInfo provider = Registration.LOSTCITY_FEATURE.get()
                .getDimensionInfo((WorldGenLevel) level);
        if (provider == null) {
            Chat.fail(source, "No Lost Cities profile is attached to this dimension",
                    String.valueOf(level.dimension().location()),
                    "Run it in a dimension Lost Cities generates, as in /execute in "
                            + "lostcities:lostcity run lcdev verify");
            return 0;
        }
        ChunkPos centre = new ChunkPos(BlockPos.containing(source.getPosition()));
        int faultsBefore = FaultReport.count();

        // ------------------------------------------------------------ the plan
        Map<String, Seen> buildings = new LinkedHashMap<>();
        Map<String, Seen> multis = new LinkedHashMap<>();
        JsonArray planFaults = new JsonArray();
        int city = 0;
        int built = 0;
        for (int cx = centre.x - radius; cx <= centre.x + radius; cx++) {
            for (int cz = centre.z - radius; cz <= centre.z + radius; cz++) {
                BuildingInfo info;
                try {
                    info = BuildingInfo.getBuildingInfo(
                            new ChunkCoord(provider.getType(), cx, cz), provider);
                } catch (RuntimeException e) {
                    // The fault a chunk here would hit when generated. Kept, with
                    // the chunk, and the square is still walked to its end.
                    if (planFaults.size() < 20) {
                        JsonObject o = new JsonObject();
                        o.addProperty("chunkX", cx);
                        o.addProperty("chunkZ", cz);
                        o.addProperty("fault", e.getClass().getSimpleName() + ": "
                                + e.getMessage());
                        planFaults.add(o);
                    }
                    continue;
                }
                if (info.isCity) {
                    city++;
                }
                if (!info.hasBuilding) {
                    continue;
                }
                built++;
                JsonObject sample = sample(info, cx, cz);
                Seen seen = buildings.computeIfAbsent(
                        String.valueOf(info.getBuilding().getId()), k -> new Seen());
                seen.chunks++;
                if (seen.samples.size() < 3) {
                    seen.samples.add(sample);
                }
                ILostChunkInfo.MultiBuildingInfo multi = info.multiBuildingPos.isMulti()
                        ? info.getMultiBuildingInfo() : null;
                if (multi != null && multi.offsetX() == 0 && multi.offsetZ() == 0) {
                    Seen whole = multis.computeIfAbsent(
                            String.valueOf(multi.buildingType()), k -> new Seen());
                    whole.chunks++;
                    if (whole.samples.size() < 3) {
                        JsonObject o = sample.deepCopy();
                        o.addProperty("chunksX", multi.w());
                        o.addProperty("chunksZ", multi.h());
                        whole.samples.add(o);
                    }
                }
            }
        }

        // ---------------------------------------------------------- the blocks
        int generated = 0;
        for (Map<String, Seen> each : List.of(multis, buildings)) {
            for (Map.Entry<String, Seen> e : each.entrySet()) {
                JsonObject first = e.getValue().samples.get(0);
                int w = first.has("chunksX") ? first.get("chunksX").getAsInt() : 1;
                int h = first.has("chunksZ") ? first.get("chunksZ").getAsInt() : 1;
                if (generated + w * h > MAX_GENERATED) {
                    continue;
                }
                int cx = first.get("chunkX").getAsInt();
                int cz = first.get("chunkZ").getAsInt();
                // Reading the box is what generates it: a chunk asked for a block
                // it does not have yet is made on the spot.
                look(level, first, e.getKey(), cx, cz, w, h);
                generated += w * h;
            }
        }

        // ------------------------------------------------------- never chosen
        Set<String> wanted = new LinkedHashSet<>();
        for (String word : namespaces.trim().split("\\s+")) {
            if (!word.isEmpty()) {
                wanted.add(word);
            }
        }
        List<String> never = new ArrayList<>();
        if (!wanted.isEmpty()) {
            for (ResourceLocation id : level.registryAccess()
                    .registryOrThrow(CustomRegistries.BUILDING_REGISTRY_KEY).keySet()) {
                if (wanted.contains(id.getNamespace())
                        && !buildings.containsKey(id.toString())) {
                    never.add(id.toString());
                }
            }
        }

        List<FaultReport.Fault> faults = FaultReport.since(faultsBefore);

        if (Reply.capturing()) {
            Reply.data("dimension", String.valueOf(level.dimension().location()));
            Reply.data("profile", provider.getProfile().getName());
            Reply.data("worldStyle", provider.getWorldStyle().getName());
            Reply.data("centreChunkX", centre.x);
            Reply.data("centreChunkZ", centre.z);
            Reply.data("radius", radius);
            Reply.data("chunks", (2 * radius + 1) * (2 * radius + 1));
            Reply.data("cityChunks", city);
            Reply.data("buildingChunks", built);
            Reply.data("generated", generated);
            Reply.data("buildings", list(buildings));
            Reply.data("multibuildings", list(multis));
            JsonArray neverOut = new JsonArray();
            never.forEach(neverOut::add);
            Reply.data("neverChosen", neverOut);
            Reply.data("planFaults", planFaults);
            JsonArray faultsOut = new JsonArray();
            for (FaultReport.Fault f : faults) {
                JsonObject o = new JsonObject();
                o.addProperty("chunkX", f.chunkX());
                o.addProperty("chunkZ", f.chunkZ());
                o.addProperty("fault", f.fault());
                JsonArray detail = new JsonArray();
                f.detail().forEach(detail::add);
                o.add("detail", detail);
                faultsOut.add(o);
            }
            Reply.data("faults", faultsOut);
        }

        Chat.header(source, "Verified", (2 * radius + 1) + " by " + (2 * radius + 1)
                + " chunks around " + centre.x + ", " + centre.z);
        Chat.kv(source, "profile", provider.getProfile().getName());
        Chat.kv(source, "city chunks", city + ", " + built + " with a building");
        for (Map.Entry<String, Seen> e : multis.entrySet()) {
            Chat.kv(source, e.getKey(), e.getValue().chunks + " placed whole");
        }
        for (Map.Entry<String, Seen> e : buildings.entrySet()) {
            Chat.kv(source, e.getKey(), e.getValue().chunks + " chunks");
        }
        Chat.kv(source, "generated", generated + " chunks, one of each");
        if (!never.isEmpty()) {
            Chat.warn(source, never.size() + " buildings were never chosen in this "
                    + "square: " + String.join(", ", never));
            Chat.note(source, "A wider square may find them. One that no city style "
                    + "names is never chosen anywhere.");
        }
        int failed = planFaults.size() + faults.size();
        if (failed > 0) {
            Chat.fail(source, failed + " chunks faulted", faults.isEmpty()
                            ? planFaults.get(0).getAsJsonObject().get("fault")
                            .getAsString()
                            : faults.get(0).fault(),
                    "Each is in the log with the chunk it was in. Under json they "
                            + "are in data.faults and data.planFaults");
            return 0;
        }
        if (built == 0) {
            Chat.fail(source, "No building was chosen anywhere in the square",
                    city + " city chunks",
                    city == 0 ? "No chunk here is city. The profile's cityChance "
                            + "decides that" : "The city style names no building "
                            + "that the profile allows here");
            return 0;
        }
        return 1;
    }

    /** One chunk's building as the plan has it. */
    private static JsonObject sample(BuildingInfo info, int cx, int cz) {
        JsonObject o = new JsonObject();
        o.addProperty("chunkX", cx);
        o.addProperty("chunkZ", cz);
        o.addProperty("floors", info.getNumFloors());
        o.addProperty("cellars", info.getNumCellars());
        o.addProperty("groundY", info.getCityGroundLevel());
        JsonArray parts = new JsonArray();
        for (int i = -info.getNumCellars(); i <= info.getNumFloors(); i++) {
            BuildingPart part = info.getFloor(i);
            parts.add(part == null ? "NOTHING MATCHED" : String.valueOf(part.getId()));
        }
        o.add("parts", parts);
        return o;
    }

    /**
     * Give a generated sample the box that holds it, the command that looks at
     * that box, and what stands in it now.
     */
    private static void look(ServerLevel level, JsonObject sample, String id,
                             int cx, int cz, int w, int h) {
        int ground = sample.get("groundY").getAsInt();
        int low = Math.max(level.getMinBuildHeight(),
                ground - sample.get("cellars").getAsInt() * 6);
        int high = Math.min(level.getMaxBuildHeight() - 1,
                ground + (sample.get("floors").getAsInt() + 1) * 6 + TOP_ROOM);
        String name = id.substring(id.indexOf(':') + 1).replaceAll("[^A-Za-z0-9_]", "_");
        sample.addProperty("generated", true);
        sample.addProperty("look", "lcdev look " + (cx * 16) + " " + low + " "
                + (cz * 16) + " " + (cx * 16 + w * 16 - 1) + " " + high + " "
                + (cz * 16 + h * 16 - 1) + " " + name);
        BlockVolume volume = BlockVolume.capture(level,
                new BlockPos(cx * 16, low, cz * 16), w * 16, high - low + 1, h * 16);
        sample.addProperty("blocks", volume.solid());
        JsonObject counts = new JsonObject();
        volume.counts().entrySet().stream().limit(12)
                .forEach(e -> counts.addProperty(e.getKey(), e.getValue()));
        sample.add("counts", counts);
    }

    private static JsonArray list(Map<String, Seen> seen) {
        JsonArray out = new JsonArray();
        for (Map.Entry<String, Seen> e : seen.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.getKey());
            o.addProperty("chunks", e.getValue().chunks);
            JsonArray samples = new JsonArray();
            e.getValue().samples.forEach(samples::add);
            o.add("samples", samples);
            out.add(o);
        }
        return out;
    }
}
