package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.schem.BlockVolume;
import com.rinkynooble.lostcitiesdevtool.schem.Schematics;
import com.rinkynooble.lostcitiesdevtool.schem.Views;
import com.rinkynooble.lostcitiesdevtool.workshop.Boundaries;
import com.rinkynooble.lostcitiesdevtool.workshop.Folders;
import com.rinkynooble.lostcitiesdevtool.workshop.Notes;
import com.rinkynooble.lostcitiesdevtool.workshop.SettingsStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * {@code /lcdev look}: a plot, or any box of the world, written out as text and as
 * pictures.
 *
 * <p>The eyes of a builder with no body. On a plot it shows what stands there; over
 * a box in a generated city it shows what Lost Cities made of a building, which is
 * the only way to see that without walking there.
 */
public final class LookCommand {

    private LookCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("look")
                        .requires(s -> s.hasPermission(2))
                        .executes(ctx -> plot(ctx, ""))
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> box(ctx, ""))
                                        .then(Commands.argument("words",
                                                        StringArgumentType.greedyString())
                                                .executes(ctx -> box(ctx,
                                                        StringArgumentType.getString(
                                                                ctx, "words"))))))
                        // After the box, so that three numbers are read as a
                        // corner and anything else as a word.
                        .then(Commands.argument("options",
                                        StringArgumentType.greedyString())
                                .executes(ctx -> plot(ctx, StringArgumentType.getString(
                                        ctx, "options"))))));
    }

    /**
     * The words after a look: a name for the folder, and {@code cut=<n>}.
     *
     * @param name null when no word named one
     * @param cut  the layer of each level a plan looks down from
     */
    private record Words(@Nullable String name, int cut) {

        /** Null, with the reason already reported, for a word that is neither. */
        @Nullable
        static Words of(CommandSourceStack source, String words) {
            String name = null;
            int cut = Boundaries.STRIDE - 1;
            for (String word : words.trim().split("\\s+")) {
                if (word.startsWith("cut=")) {
                    try {
                        cut = Integer.parseInt(word.substring(4));
                    } catch (NumberFormatException e) {
                        cut = -1;
                    }
                    if (cut < 0 || cut >= Boundaries.STRIDE) {
                        Chat.fail(source, "That is not a layer of a level", word,
                                "cut=0 to cut=5: the layer of each level a plan "
                                        + "looks down from. 5 is the whole level");
                        return null;
                    }
                } else if (!word.isEmpty() && name == null
                        && word.matches("[A-Za-z0-9_.+-]+")) {
                    name = word;
                } else if (!word.isEmpty()) {
                    Chat.fail(source, "That is not a word look takes", word,
                            "A name for the folder, and cut=<0 to 5>");
                    return null;
                }
            }
            return new Words(name, cut);
        }
    }

    /** The plot under the caller, from its first block to the top of what is there. */
    private static int plot(CommandContext<CommandSourceStack> ctx, String options) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "look", () -> {
            Words words = Words.of(source, options);
            if (words == null) {
                return 0;
            }
            Layout.Plot plot = CommandSupport.plotUnder(source,
                    "Stand on a plot, or name one: /lcdev at <plot> lcdev look. "
                            + "/lcdev look <from> <to> looks at any box");
            if (plot == null) {
                return 0;
            }
            ServerLevel level = source.getLevel();
            int top;
            try {
                top = Boundaries.topOf(level, plot,
                        SettingsStore.load(source.getServer(), plot.id()));
            } catch (IOException e) {
                top = Boundaries.highestIn(level, plot) + 1;
            }
            int sizeY = Math.max(1, top - Boundaries.BASE);
            if (Reply.capturing()) {
                Reply.data("plot", CommandSupport.describe(source.getServer(), level,
                        plot));
            }
            return write(source, level, words.name() != null ? words.name()
                            : plot.id().replace('/', '_'), words.cut(),
                    new BlockPos(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                    plot.width() * 16, sizeY, plot.height() * 16);
        });
    }

    /** Any box, in the dimension the caller is in. */
    private static int box(CommandContext<CommandSourceStack> ctx, String after) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "look", () -> {
            Words words = Words.of(source, after);
            if (words == null) {
                return 0;
            }
            BlockPos a = BlockPosArgument.getBlockPos(ctx, "from");
            BlockPos b = BlockPosArgument.getBlockPos(ctx, "to");
            BlockPos min = new BlockPos(Math.min(a.getX(), b.getX()),
                    Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
            int sizeX = Math.abs(a.getX() - b.getX()) + 1;
            int sizeY = Math.abs(a.getY() - b.getY()) + 1;
            int sizeZ = Math.abs(a.getZ() - b.getZ()) + 1;
            if (sizeX > 160 || sizeZ > 160
                    || (long) sizeX * sizeY * sizeZ > BlockVolume.MAX_CELLS) {
                Chat.fail(source, "That box is too large to look at",
                        sizeX + " by " + sizeY + " by " + sizeZ,
                        "At most 160 across each way, and " + BlockVolume.MAX_CELLS
                                + " blocks in all");
                return 0;
            }
            return write(source, source.getLevel(), words.name() != null
                    ? words.name() : "box", words.cut(), min, sizeX, sizeY, sizeZ);
        });
    }

    private static int write(CommandSourceStack source, ServerLevel level, String name,
                             int cut, BlockPos min, int sizeX, int sizeY, int sizeZ)
            throws IOException {
        Path folder = Folders.inside(Folders.views(), name);
        if (folder == null) {
            Chat.fail(source, "That name leaves the views folder", name, null);
            return 0;
        }
        BlockVolume volume = BlockVolume.capture(level, min, sizeX, sizeY, sizeZ);
        Path text = folder.resolve("blocks.json");
        JsonArray notes = Notes.inBox(source.getServer(), level, min, sizeX, sizeY,
                sizeZ);
        Schematics.writeText(text, volume, notes);
        Map<String, Path> images = writeImages(source, volume, folder);
        List<Views.Plan> plans = images == null ? List.of()
                : Views.plans(volume, folder, cut, images);

        int solid = volume.solid();
        Map<String, Integer> counts = volume.counts();
        if (Reply.capturing()) {
            JsonObject box = new JsonObject();
            box.addProperty("dimension", String.valueOf(level.dimension().location()));
            box.addProperty("x", min.getX());
            box.addProperty("y", min.getY());
            box.addProperty("z", min.getZ());
            Reply.data("min", box);
            JsonArray size = new JsonArray();
            size.add(sizeX);
            size.add(sizeY);
            size.add(sizeZ);
            Reply.data("size", size);
            Reply.data("blocks", solid);
            Reply.data("height", volume.height());
            Reply.data("blockEntities", volume.blockEntities());
            Reply.data("commandBlocks", volume.commandBlocks());
            Reply.data("notes", notes);
            JsonArray levels = new JsonArray();
            for (Views.Plan plan : plans) {
                JsonObject o = new JsonObject();
                o.addProperty("level", plan.index());
                o.addProperty("fromY", plan.fromY());
                o.addProperty("toY", plan.toY());
                o.addProperty("blocks", plan.blocks());
                if (plan.file() != null) {
                    o.addProperty("image", plan.file().toString());
                }
                levels.add(o);
            }
            Reply.data("plans", levels);
            JsonObject byBlock = new JsonObject();
            counts.forEach(byBlock::addProperty);
            Reply.data("counts", byBlock);
            Reply.data("text", text.toString());
            if (images != null) {
                JsonObject files = new JsonObject();
                images.forEach((side, file) -> files.addProperty(side, file.toString()));
                Reply.data("images", files);
            }
        }

        Chat.header(source, "Looked", name);
        Chat.kv(source, "size", sizeX + " by " + sizeY + " by " + sizeZ);
        Chat.kv(source, "blocks", solid + ", " + counts.size()
                + (counts.size() == 1 ? " kind" : " kinds"));
        Chat.path(source, "text", text.toString());
        if (images != null) {
            Chat.path(source, "pictures", images.get("sheet").toString());
            if (images.containsKey("plans")) {
                Chat.path(source, "inside, level by level",
                        images.get("plans").toString());
            }
        }
        if (!notes.isEmpty()) {
            Chat.kv(source, "notes", notes.size() + ", in the text");
        }
        return 1;
    }

    /**
     * The pictures, or null with a warning where this Java cannot draw one.
     *
     * <p>Drawing needs the desktop module, which a cut-down Java for servers may
     * leave out. The text is the exact answer and is already written, so a missing
     * picture is said and not fatal.
     */
    @Nullable
    private static Map<String, Path> writeImages(CommandSourceStack source,
                                                 BlockVolume volume, Path folder)
            throws IOException {
        try {
            return Views.write(volume, folder);
        } catch (LinkageError e) {
            Chat.warn(source, "No pictures: this Java has no image support ("
                    + e.getClass().getSimpleName() + "). The text was written.");
            return null;
        }
    }
}
