package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.schem.BlockVolume;
import com.rinkynooble.lostcitiesdevtool.schem.Diff;
import com.rinkynooble.lostcitiesdevtool.schem.Schematics;
import com.rinkynooble.lostcitiesdevtool.workshop.Baselines;
import com.rinkynooble.lostcitiesdevtool.workshop.Boundaries;
import com.rinkynooble.lostcitiesdevtool.workshop.Folders;
import com.rinkynooble.lostcitiesdevtool.workshop.Notes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * {@code /lcdev diff}: the cells a person changed, and only those.
 *
 * <p>Three questions, one answer shape:
 *
 * <ul>
 *   <li>{@code diff} on a plot: what changed since an import or a paste last
 *       filled it.
 *   <li>{@code diff <file>} on a plot: the plot against a file, set down where
 *       {@code schem place} would set it.
 *   <li>{@code diff <file> <x> <y> <z>}: any box of any dimension against a file
 *       whose lowest north west corner is put there, which is where the game's
 *       own {@code /place template} puts one.
 * </ul>
 *
 * <p>It reads the world, so it answers from what is standing and not from a
 * clipboard somebody may or may not have copied after their last change.
 */
public final class DiffCommand {

    /** The most cells a reply carries. The file beside it carries all of them. */
    private static final int IN_REPLY = 200;
    private static final int IN_FILE = 100000;

    private DiffCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("diff")
                        .requires(s -> s.hasPermission(2))
                        .executes(DiffCommand::sinceFilled)
                        .then(SchemCommand.file()
                                .executes(ctx -> onPlot(ctx, ""))
                                .then(Commands.argument("at", BlockPosArgument.blockPos())
                                        .executes(ctx -> atPosition(ctx, ""))
                                        .then(Commands.argument("words",
                                                        StringArgumentType.greedyString())
                                                .executes(ctx -> atPosition(ctx,
                                                        StringArgumentType.getString(
                                                                ctx, "words")))))
                                .then(Commands.argument("options",
                                                StringArgumentType.greedyString())
                                        .executes(ctx -> onPlot(ctx,
                                                StringArgumentType.getString(ctx,
                                                        "options")))))));
    }

    // ------------------------------------------------------- since it was filled

    private static int sinceFilled(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "diff", () -> {
            Layout.Plot plot = plot(source);
            if (plot == null) {
                return 0;
            }
            ServerLevel level = source.getLevel();
            List<Diff.Cell> cells = Baselines.changes(source.getServer(), level, plot);
            if (cells == null) {
                Chat.fail(source, "Nothing was kept to compare this plot with",
                        plot.id(), "A plot is kept as it stood when /lcdev import or "
                                + "/lcdev schem place filled it, from build dev3 on. "
                                + "Fill it again, or compare it with a file: /lcdev "
                                + "diff <file>");
                return 0;
            }
            return report(source, level, plot.id().replace('/', '_'),
                    "the plot as it was last imported or pasted", "the plot as it "
                            + "stands", Baselines.info(source.getServer(), plot.id()),
                    new BlockPos(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                    plot.width() * 16, plot.height() * 16, cells);
        });
    }

    private static Layout.Plot plot(CommandSourceStack source) {
        Layout.Plot plot = CommandSupport.plotUnder(source,
                "Name the plot: /lcdev at <plot> lcdev diff. /lcdev diff <file> <x> "
                        + "<y> <z> compares any box with a file");
        if (plot != null && plot.row() == null) {
            Chat.fail(source, "The front desk holds settings, not a building",
                    plot.id(), "Compare a plot of a row, as in building/1x1/0");
            return null;
        }
        return plot;
    }

    // ------------------------------------------------------------ against a file

    private static int onPlot(CommandContext<CommandSourceStack> ctx, String options) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "diff", () -> {
            boolean corner = false;
            int lift = 0;
            String folder = null;
            for (String word : options.trim().split("\\s+")) {
                if (word.equals("corner")) {
                    corner = true;
                } else if (word.startsWith("name=")) {
                    folder = word.substring(5);
                } else if (word.startsWith("y=")) {
                    try {
                        lift = Integer.parseInt(word.substring(2));
                    } catch (NumberFormatException e) {
                        Chat.fail(source, "That option does not hold a number", word,
                                null);
                        return 0;
                    }
                } else if (!word.isEmpty()) {
                    Chat.fail(source, "That is not an option", word,
                            "corner and y=<blocks up>, as the file was placed, "
                                    + "name=<folder> for where the answer is "
                                    + "written, or three coordinates for a box that "
                                    + "is not a plot");
                    return 0;
                }
            }
            String name = StringArgumentType.getString(ctx, "file");
            Layout.Plot plot = plot(source);
            if (plot == null) {
                return 0;
            }
            Path file = SchemCommand.resolve(source, name);
            Schematics.Loaded loaded = file == null ? null
                    : SchemCommand.load(source, file);
            if (loaded == null) {
                return 0;
            }
            BlockVolume volume = loaded.volume();
            int plotX = plot.width() * 16;
            int plotZ = plot.height() * 16;
            if (volume.sizeX > plotX || volume.sizeZ > plotZ || lift < 0) {
                Chat.fail(source, "The file does not fit the plot that way",
                        volume.sizeX + " by " + volume.sizeZ + " on a plot of "
                                + plotX + " by " + plotZ + ", " + lift + " up", null);
                return 0;
            }
            ServerLevel level = source.getLevel();
            int stood = Boundaries.highestIn(level, plot) - Boundaries.BASE + 1;
            int height = Math.max(lift + volume.sizeY, Math.max(1, stood));
            BlockPos min = new BlockPos(plot.blockMinX(), Boundaries.BASE,
                    plot.blockMinZ());
            // Over the whole plot and not only the file's own box, so a block set
            // beside the building or a storey added on top shows as added.
            BlockVolume was = volume.within(plotX, height, plotZ,
                    corner ? 0 : (plotX - volume.sizeX) / 2, lift,
                    corner ? 0 : (plotZ - volume.sizeZ) / 2);
            SchemCommand.unknown(source, loaded);
            return report(source, level, folder != null ? folder
                            : plot.id().replace('/', '_'), "the file " + name,
                    "the plot as it stands", null, min, plotX, plotZ,
                    Diff.between(was, BlockVolume.capture(level, min, plotX, height,
                            plotZ), true));
        });
    }

    private static int atPosition(CommandContext<CommandSourceStack> ctx, String words) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "diff", () -> {
            String folder = null;
            for (String word : words.trim().split("\\s+")) {
                if (word.startsWith("name=")) {
                    folder = word.substring(5);
                } else if (!word.isEmpty()) {
                    Chat.fail(source, "That is not an option", word,
                            "name=<folder>, for where the answer is written. Three "
                                    + "compares of one file otherwise write one "
                                    + "diff.json");
                    return 0;
                }
            }
            String name = StringArgumentType.getString(ctx, "file");
            BlockPos min = BlockPosArgument.getBlockPos(ctx, "at");
            Path file = SchemCommand.resolve(source, name);
            Schematics.Loaded loaded = file == null ? null
                    : SchemCommand.load(source, file);
            if (loaded == null) {
                return 0;
            }
            BlockVolume volume = loaded.volume();
            ServerLevel level = source.getLevel();
            if (min.getY() < level.getMinBuildHeight()
                    || min.getY() + volume.sizeY > level.getMaxBuildHeight()) {
                Chat.fail(source, "The file does not fit the world at that height",
                        volume.sizeY + " high from y " + min.getY(), null);
                return 0;
            }
            SchemCommand.unknown(source, loaded);
            String stem = Path.of(name).getFileName().toString();
            stem = stem.contains(".") ? stem.substring(0, stem.lastIndexOf('.')) : stem;
            return report(source, level, folder != null ? folder
                            : stem.replaceAll("[^A-Za-z0-9_.-]", "_"),
                    "the file " + name, "the world at " + min.getX() + " "
                            + min.getY() + " " + min.getZ(), null, min, volume.sizeX,
                    volume.sizeZ, Diff.between(volume, BlockVolume.capture(level, min,
                            volume.sizeX, volume.sizeY, volume.sizeZ), true));
        });
    }

    // ---------------------------------------------------------------- the answer

    /**
     * @param was      what the comparison reads from, in words
     * @param now      what it reads to. {@code added} is in this and not in that
     * @param baseline when and from what a plot was filled, or null
     */
    private static int report(CommandSourceStack source, ServerLevel level,
                              String name, String was, String now,
                              @javax.annotation.Nullable JsonObject baseline,
                              BlockPos min, int sizeX, int sizeZ,
                              List<Diff.Cell> cells) throws IOException {
        String against = was.startsWith("the file ") ? was.substring(9) : was;
        Path folder = Folders.inside(Folders.views(), name);
        if (folder == null) {
            Chat.fail(source, "That name leaves the views folder", name, null);
            return 0;
        }
        JsonObject box = new JsonObject();
        box.addProperty("dimension", String.valueOf(level.dimension().location()));
        box.addProperty("x", min.getX());
        box.addProperty("y", min.getY());
        box.addProperty("z", min.getZ());
        JsonArray notes = Notes.inBox(source.getServer(), level, min, sizeX,
                level.getMaxBuildHeight() - min.getY(), sizeZ);

        JsonObject doc = new JsonObject();
        doc.addProperty("format", "lcdev-diff");
        doc.addProperty("against", against);
        doc.addProperty("was", was);
        doc.addProperty("now", now);
        if (baseline != null) {
            doc.add("baseline", baseline);
        }
        doc.add("min", box);
        Diff.summary(cells, IN_FILE).entrySet()
                .forEach(e -> doc.add(e.getKey(), e.getValue()));
        doc.add("notes", notes);
        Path file = folder.resolve("diff.json");
        Files.createDirectories(folder);
        Files.writeString(file, Json.PRETTY.toJson(doc) + "\n", StandardCharsets.UTF_8);

        JsonObject summary = Diff.summary(cells, IN_REPLY);
        if (Reply.capturing()) {
            Reply.data("against", against);
            // Which way it reads: `added` stands in `now` and not in `was`.
            Reply.data("was", was);
            Reply.data("now", now);
            if (baseline != null) {
                Reply.data("baseline", baseline);
            }
            Reply.data("min", box);
            summary.entrySet().forEach(e -> Reply.data(e.getKey(), e.getValue()));
            Reply.data("notes", notes);
            Reply.data("file", file.toString());
        }

        Chat.header(source, "Compared", name);
        Chat.kv(source, "from", was);
        Chat.kv(source, "to", now);
        Chat.kv(source, "changed", cells.size() + (cells.size() == 1 ? " cell" : " cells")
                + (cells.isEmpty() ? "" : ": " + summary.get("byKind")));
        int used = summary.get("sideEffects").getAsInt();
        if (used > 0) {
            Chat.note(source, used + " of them look like use and not building: a "
                    + "container opened, a door left open");
        }
        int shown = 0;
        for (Diff.Cell cell : cells) {
            if (shown++ == 8) {
                Chat.note(source, "and " + (cells.size() - 8) + " more, in the file");
                break;
            }
            Chat.kv(source, cell.x() + " " + cell.y() + " " + cell.z(),
                    cell.kind() + ": " + cell.was() + " to " + cell.now());
        }
        if (!notes.isEmpty()) {
            Chat.kv(source, "notes", String.valueOf(notes.size()));
        }
        Chat.path(source, "every cell", file.toString());
        return 1;
    }
}
