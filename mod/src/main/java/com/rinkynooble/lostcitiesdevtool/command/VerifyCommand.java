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

    /** How many unchosen buildings a reply names. Their count is always given. */
    private static final int NEVER_LISTED = 100;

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
                                .then(Commands.argument("words",
                                                StringArgumentType.greedyString())
                                        .executes(ctx -> verify(ctx,
                                                IntegerArgumentType.getInteger(ctx,
                                                        "radius"),
                                                StringArgumentType.getString(ctx,
                                                        "words")))))));
    }

    /** One building, or one multibuilding, as the square holds it. */
    private static final class Seen {
        int chunks;
        final List<JsonObject> samples = new ArrayList<>();
        /** Each list of parts a copy was built from, and each height, met so far. */
        final Set<String> variants = new LinkedHashSet<>();
        final Set<Integer> floors = new java.util.TreeSet<>();

        /**
         * Keep a copy as a sample if it shows something the samples do not.
         *
         * <p>The first copies found were the samples, and a building that comes in
         * three heights gave two of one and none of another: reported from a tower
         * of six to eight storeys whose samples were six, six and eight. Now a
         * copy of a height not yet sampled, or built from a list of parts not yet
         * sampled, takes the place of a sample that repeats another.
         */
        void offer(JsonObject sample, int most) {
            chunks++;
            String parts = sample.get("parts").toString();
            int height = sample.get("floors").getAsInt();
            boolean newParts = variants.size() < 256 && variants.add(parts);
            boolean newHeight = floors.add(height);
            if (samples.size() < most) {
                samples.add(sample);
                return;
            }
            if (!newParts && !newHeight) {
                return;
            }
            for (int i = samples.size() - 1; i >= 0; i--) {
                if (repeats(i, newHeight)) {
                    samples.set(i, sample);
                    return;
                }
            }
        }

        /** Whether another sample has this one's height, or its parts. */
        private boolean repeats(int i, boolean byHeight) {
            JsonObject one = samples.get(i);
            for (int j = 0; j < samples.size(); j++) {
                if (j == i) {
                    continue;
                }
                JsonObject other = samples.get(j);
                if (byHeight ? one.get("floors").equals(other.get("floors"))
                        : one.get("parts").equals(other.get("parts"))) {
                    return true;
                }
            }
            return false;
        }
    }

    private static int verify(CommandContext<CommandSourceStack> ctx, int radius,
                              String words) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "verify",
                () -> verify(source, radius, words));
    }

    private static int verify(CommandSourceStack source, int radius, String words) {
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
        // The words after the radius, each told apart by its shape: a namespace to
        // list the unchosen buildings of, a building to generate before the rest,
        // and where the square's middle is.
        Set<String> wanted = new LinkedHashSet<>();
        List<String> named = new ArrayList<>();
        ChunkPos centre = new ChunkPos(BlockPos.containing(source.getPosition()));
        int most = 3;
        for (String word : words.trim().split("\\s+")) {
            if (word.startsWith("samples=")) {
                try {
                    most = Integer.parseInt(word.substring(8));
                } catch (NumberFormatException e) {
                    most = 0;
                }
                if (most < 1 || most > 8) {
                    Chat.fail(source, "That is not a number of samples", word,
                            "samples=1 to samples=8. Three without it");
                    return 0;
                }
            } else if (word.startsWith("centre=")) {
                try {
                    String[] at = word.substring(7).split(",");
                    centre = new ChunkPos(Integer.parseInt(at[0]),
                            Integer.parseInt(at[1]));
                } catch (RuntimeException e) {
                    Chat.fail(source, "That centre is not two chunk numbers", word,
                            "A chunk's x and z, as in centre=40,-12");
                    return 0;
                }
            } else if (word.indexOf(':') > 0) {
                named.add(word);
            } else if (!word.isEmpty()) {
                wanted.add(word);
            }
        }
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
                String id = String.valueOf(info.getBuilding().getId());
                JsonObject sample = sample(info, cx, cz);
                box(level, sample, id, 1, 1);
                buildings.computeIfAbsent(id, k -> new Seen()).offer(sample, most);
                ILostChunkInfo.MultiBuildingInfo multi = info.multiBuildingPos.isMulti()
                        ? info.getMultiBuildingInfo() : null;
                if (multi != null && multi.offsetX() == 0 && multi.offsetZ() == 0) {
                    // A turned copy is reported under the multibuilding it was turned from.
                    String whole0 = info.multiBuilding == null ? String.valueOf(multi.buildingType())
                            : com.rinkynooble.lostcitiesdevtool.variants.Variants.multiId(info.multiBuilding);
                    Seen whole = multis.computeIfAbsent(whole0, k -> new Seen());
                    JsonObject o = sample.deepCopy();
                    o.addProperty("chunksX", multi.w());
                    o.addProperty("chunksZ", multi.h());
                    box(level, o, whole0,
                            multi.w(), multi.h());
                    whole.offer(o, most);
                }
            }
        }

        // ---------------------------------------------------------- the blocks
        // The buildings the caller named come first, then those of the namespaces
        // it gave, then the rest. A large pack has more buildings than one run
        // generates, and the caller's own are the ones it asked about: reported
        // from a pack of 454 buildings, every sample of the one in question came
        // back not generated.
        List<Map<String, Seen>> both = List.of(multis, buildings);
        Set<Map.Entry<String, Seen>> order = new LinkedHashSet<>();
        JsonArray namedNotChosen = new JsonArray();
        for (String id : named) {
            int before = order.size();
            for (Map<String, Seen> each : both) {
                for (Map.Entry<String, Seen> e : each.entrySet()) {
                    if (e.getKey().equals(id)) {
                        order.add(e);
                    }
                }
            }
            if (order.size() == before) {
                namedNotChosen.add(id);
            }
        }
        for (Map<String, Seen> each : both) {
            for (Map.Entry<String, Seen> e : each.entrySet()) {
                if (wanted.contains(e.getKey().substring(0,
                        Math.max(0, e.getKey().indexOf(':'))))) {
                    order.add(e);
                }
            }
        }
        for (Map<String, Seen> each : both) {
            order.addAll(each.entrySet());
        }
        int generated = 0;
        for (Map.Entry<String, Seen> e : order) {
            JsonObject first = e.getValue().samples.get(0);
            int w = first.has("chunksX") ? first.get("chunksX").getAsInt() : 1;
            int h = first.has("chunksZ") ? first.get("chunksZ").getAsInt() : 1;
            if (generated + w * h > MAX_GENERATED) {
                continue;
            }
            // Reading the box is what generates it: a chunk asked for a block
            // it does not have yet is made on the spot.
            generate(level, first, w, h);
            generated += w * h;
        }

        // ------------------------------------------------------- never chosen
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
            // The count is the whole of it. The list stops at a hundred: a pack
            // built in regions leaves hundreds outside any one square, and 389 of
            // them made a reply of 90,000 characters.
            JsonArray neverOut = new JsonArray();
            never.stream().limit(NEVER_LISTED).forEach(neverOut::add);
            Reply.data("neverChosenCount", never.size());
            Reply.data("neverChosen", neverOut);
            Reply.data("namedNotChosen", namedNotChosen);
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
                    + "square: " + String.join(", ", never.subList(0,
                            Math.min(never.size(), 20)))
                    + (never.size() > 20 ? " and " + (never.size() - 20) + " more"
                            : ""));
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
        // Which way it faces and which skin it wears, as the DevTool's keys chose.
        com.rinkynooble.lostcitiesdevtool.variants.GenContext.Instance inst =
                com.rinkynooble.lostcitiesdevtool.variants.GenContext.instance(info);
        o.addProperty("rotation", inst.quarters() * 90);
        if (inst.skin() != null) {
            o.addProperty("skin", inst.skin());
        }
        JsonArray parts = new JsonArray();
        for (int i = -info.getNumCellars(); i <= info.getNumFloors(); i++) {
            BuildingPart part = info.getFloor(i);
            parts.add(part == null ? "NOTHING MATCHED" : String.valueOf(part.getId()));
        }
        o.add("parts", parts);
        return o;
    }

    /** The lowest and highest layer of the box a sample's building stands in. */
    private static int[] span(ServerLevel level, JsonObject sample) {
        int ground = sample.get("groundY").getAsInt();
        return new int[] {
                Math.max(level.getMinBuildHeight(),
                        ground - sample.get("cellars").getAsInt() * 6),
                Math.min(level.getMaxBuildHeight() - 1,
                        ground + (sample.get("floors").getAsInt() + 1) * 6 + TOP_ROOM)};
    }

    /**
     * Give a sample the command that looks at its box, generated or not.
     *
     * <p>Every sample, because a run generates 64 chunks and a pack can hold more
     * buildings than that. Looking at a box is what generates it, so the command
     * works on a sample this run never reached, and a caller no longer has to
     * work the box out from the floors and guess at the roof.
     */
    private static void box(ServerLevel level, JsonObject sample, String id,
                            int w, int h) {
        int cx = sample.get("chunkX").getAsInt();
        int cz = sample.get("chunkZ").getAsInt();
        int[] span = span(level, sample);
        String name = id.substring(id.indexOf(':') + 1).replaceAll("[^A-Za-z0-9_]", "_");
        sample.addProperty("generated", false);
        sample.addProperty("look", "lcdev look " + (cx * 16) + " " + span[0] + " "
                + (cz * 16) + " " + (cx * 16 + w * 16 - 1) + " " + span[1] + " "
                + (cz * 16 + h * 16 - 1) + " " + name);
    }

    /** Generate a sample's box and say what stands in it. */
    private static void generate(ServerLevel level, JsonObject sample, int w, int h) {
        int cx = sample.get("chunkX").getAsInt();
        int cz = sample.get("chunkZ").getAsInt();
        int[] span = span(level, sample);
        sample.addProperty("generated", true);
        BlockVolume volume = BlockVolume.capture(level,
                new BlockPos(cx * 16, span[0], cz * 16), w * 16,
                span[1] - span[0] + 1, h * 16);
        sample.addProperty("blocks", volume.solid());
        sample.addProperty("commandBlocks", volume.commandBlocks());
        sample.addProperty("commandBlocksRun", volume.commandBlocksRun());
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
            // How many different lists of parts its copies were built from, and
            // each height it came in: what the samples have to cover.
            o.addProperty("variants", e.getValue().variants.size());
            JsonArray heights = new JsonArray();
            e.getValue().floors.forEach(heights::add);
            o.add("floors", heights);
            JsonArray samples = new JsonArray();
            e.getValue().samples.forEach(samples::add);
            o.add("samples", samples);
            out.add(o);
        }
        return out;
    }
}
