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
import com.rinkynooble.lostcitiesdevtool.workshop.SettingsStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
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
                        .executes(ctx -> plot(ctx))
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                                .then(Commands.argument("to", BlockPosArgument.blockPos())
                                        .executes(ctx -> box(ctx, "box"))
                                        .then(Commands.argument("name",
                                                        StringArgumentType.word())
                                                .executes(ctx -> box(ctx,
                                                        StringArgumentType.getString(
                                                                ctx, "name"))))))));
    }

    /** The plot under the caller, from its first block to the top of what is there. */
    private static int plot(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "look", () -> {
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
            return write(source, level, plot.id().replace('/', '_'),
                    new BlockPos(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                    plot.width() * 16, sizeY, plot.height() * 16);
        });
    }

    /** Any box, in the dimension the caller is in. */
    private static int box(CommandContext<CommandSourceStack> ctx, String name) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "look", () -> {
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
            return write(source, source.getLevel(), name, min, sizeX, sizeY, sizeZ);
        });
    }

    private static int write(CommandSourceStack source, ServerLevel level, String name,
                             BlockPos min, int sizeX, int sizeY, int sizeZ)
            throws IOException {
        Path folder = Folders.inside(Folders.views(), name);
        if (folder == null) {
            Chat.fail(source, "That name leaves the views folder", name, null);
            return 0;
        }
        BlockVolume volume = BlockVolume.capture(level, min, sizeX, sizeY, sizeZ);
        Path text = folder.resolve("blocks.json");
        Schematics.writeText(text, volume);
        Map<String, Path> images = writeImages(source, volume, folder);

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
