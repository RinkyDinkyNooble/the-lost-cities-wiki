package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Catalogue;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.core.Settings;
import com.rinkynooble.lostcitiesdevtool.schem.BlockVolume;
import com.rinkynooble.lostcitiesdevtool.schem.Schematics;
import com.rinkynooble.lostcitiesdevtool.workshop.Baselines;
import com.rinkynooble.lostcitiesdevtool.workshop.Boundaries;
import com.rinkynooble.lostcitiesdevtool.workshop.Folders;
import com.rinkynooble.lostcitiesdevtool.workshop.PlotVolume;
import com.rinkynooble.lostcitiesdevtool.workshop.SettingsStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * {@code /lcdev schem}: a building in from a file, and a plot out to one.
 *
 * <p>Files live in one folder, {@code config/lostcitiesdevtool/schematics}, and a
 * name that leaves it is refused. A command that reads any path a caller types is a
 * way to read the machine.
 */
public final class SchemCommand {

    private static final Set<String> KNOWN = Set.of(".schem", ".nbt", ".json");

    private SchemCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("schem")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.literal("list").executes(SchemCommand::list))
                        .then(Commands.literal("info")
                                .then(file().executes(SchemCommand::info)))
                        .then(Commands.literal("place")
                                .then(file().executes(ctx -> place(ctx, ""))
                                        .then(Commands.argument("options",
                                                        StringArgumentType.greedyString())
                                                .executes(ctx -> place(ctx,
                                                        StringArgumentType.getString(
                                                                ctx, "options"))))))
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(ctx -> save(ctx, false))
                                        .then(Commands.literal("replace")
                                                .executes(ctx -> save(ctx, true)))))));
    }

    static com.mojang.brigadier.builder.RequiredArgumentBuilder<
            CommandSourceStack, String> file() {
        return Commands.argument("file", StringArgumentType.string())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                        files().stream().map(f -> f.contains("/") ? '"' + f + '"' : f),
                        builder));
    }

    /** Every building file in the folder, as a caller names it. */
    private static List<String> files() {
        Path root = Folders.schematics();
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> walk = Files.walk(root, 4)) {
            walk.filter(Files::isRegularFile)
                    .filter(f -> KNOWN.contains(extension(f.getFileName().toString())))
                    .forEach(f -> out.add(root.relativize(f).toString()
                            .replace('\\', '/')));
        } catch (IOException e) {
            // An unreadable folder lists as empty; reading a file from it says why.
        }
        out.sort(String::compareTo);
        return out;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
    }

    /** The file a caller named, or null with the reason already reported. */
    @Nullable
    static Path resolve(CommandSourceStack source, String name) {
        Path file = Folders.inside(Folders.schematics(), name);
        if (file == null) {
            Chat.fail(source, "That name leaves the schematics folder", name,
                    "Files are read from " + Folders.schematics() + " and nowhere else");
            return null;
        }
        if (!Files.isRegularFile(file)) {
            Chat.fail(source, "There is no such file", file.toString(),
                    "/lcdev schem list shows what is there. A .schem, a .nbt or a "
                            + "text building as .json");
            return null;
        }
        return file;
    }

    @Nullable
    static Schematics.Loaded load(CommandSourceStack source, Path file) {
        try {
            return Schematics.read(file, BlockVolume.lookup(source.getLevel()));
        } catch (IOException e) {
            Chat.fail(source, "That file could not be read", file.toString(),
                    String.valueOf(e.getMessage()));
            return null;
        }
    }

    // -------------------------------------------------------------------- list

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<String> files = files();
        JsonArray array = new JsonArray();
        Chat.header(source, "Schematics", files.size()
                + (files.size() == 1 ? " file" : " files"));
        for (String name : files) {
            long bytes = 0;
            try {
                bytes = Files.size(Folders.schematics().resolve(name));
            } catch (IOException e) {
                // Listed with no size; reading it says what is wrong with it.
            }
            JsonObject o = new JsonObject();
            o.addProperty("file", name);
            o.addProperty("bytes", bytes);
            array.add(o);
            Chat.kv(source, name, bytes + " bytes");
        }
        Reply.data("folder", Folders.schematics().toString());
        Reply.data("files", array);
        Chat.path(source, "folder", Folders.schematics().toString());
        return 1;
    }

    // -------------------------------------------------------------------- info

    /**
     * The levels of six a height takes, the last one part filled, and at least one.
     *
     * <p>What stands above the last whole level is a level of its own and not a
     * {@code tops} entry. A top is an alternative for the highest level, not
     * something placed above it: Lost Cities picks one part a level, and a
     * {@code top: true} entry matches the same level the last {@code floor} entry
     * does. Measured 2026-11-14: a townhouse 21 high placed as two floors and a
     * top of 3 exported both for level 2, and generated with three storeys and no
     * roof.
     */
    private static int levelsFor(int height) {
        return Math.max(1, (height + Boundaries.STRIDE - 1) / Boundaries.STRIDE);
    }

    /**
     * How a building of a given size sits on the workshop's grid.
     *
     * @param levels levels of six, at least one, the last one possibly part filled
     */
    private record Fit(int chunksX, int chunksZ, int levels, @Nullable String row) {

        static Fit of(int sizeX, int height, int sizeZ) {
            int chunksX = (sizeX + 15) / 16;
            int chunksZ = (sizeZ + 15) / 16;
            int levels = levelsFor(height);
            String row = null;
            for (Catalogue.Row r : Catalogue.rows()) {
                if ((r.id().startsWith("building/") || r.id().startsWith("multibuilding/"))
                        && r.width() == chunksX && r.height() == chunksZ) {
                    row = r.id();
                    break;
                }
            }
            return new Fit(chunksX, chunksZ, levels, row);
        }
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "schem info", () -> {
            String name = StringArgumentType.getString(ctx, "file");
            Path file = resolve(source, name);
            Schematics.Loaded loaded = file == null ? null : load(source, file);
            if (loaded == null) {
                return 0;
            }
            BlockVolume volume = loaded.volume();
            Fit fit = Fit.of(volume.sizeX, volume.height(), volume.sizeZ);
            describe(loaded, fit);

            Chat.header(source, name, loaded.format());
            Chat.kv(source, "size", volume.sizeX + " by " + volume.sizeY + " by "
                    + volume.sizeZ + ", built " + volume.height() + " high");
            Chat.kv(source, "blocks", String.valueOf(volume.solid()));
            int last = volume.height() - (fit.levels() - 1) * Boundaries.STRIDE;
            Chat.kv(source, "levels", fit.levels() + (last > 0 && last < Boundaries.STRIDE
                    ? ", the last " + last + " high" : ""));
            Chat.kv(source, "fits", fit.row() == null
                    ? "no row: wider than ten chunks" : fit.row());
            unknown(source, loaded);
            return 1;
        });
    }

    private static void describe(Schematics.Loaded loaded, Fit fit) {
        if (!Reply.capturing()) {
            return;
        }
        BlockVolume volume = loaded.volume();
        Reply.data("format", loaded.format());
        JsonArray size = new JsonArray();
        size.add(volume.sizeX);
        size.add(volume.sizeY);
        size.add(volume.sizeZ);
        Reply.data("size", size);
        Reply.data("height", volume.height());
        Reply.data("blocks", volume.solid());
        Reply.data("blockEntities", volume.blockEntities());
        Reply.data("entitiesDropped", loaded.entities());
        Reply.data("chunksX", fit.chunksX());
        Reply.data("chunksZ", fit.chunksZ());
        Reply.data("levels", fit.levels());
        if (fit.row() != null) {
            Reply.data("row", fit.row());
        }
        JsonObject counts = new JsonObject();
        volume.counts().forEach(counts::addProperty);
        Reply.data("counts", counts);
        JsonObject unknown = new JsonObject();
        loaded.unknown().forEach(unknown::addProperty);
        Reply.data("unknown", unknown);
    }

    static void unknown(CommandSourceStack source, Schematics.Loaded loaded) {
        if (loaded.entities() > 0) {
            Chat.note(source, loaded.entities() + " entities in the file are left "
                    + "out. A part of a building has nowhere to keep one.");
        }
        if (loaded.unknown().isEmpty()) {
            return;
        }
        Chat.warn(source, loaded.unknown().size() + " blocks in the file are not "
                + "in this game:");
        int shown = 0;
        for (Map.Entry<String, Integer> e : loaded.unknown().entrySet()) {
            if (shown++ == 8) {
                Chat.note(source, "and " + (loaded.unknown().size() - 8) + " more");
                break;
            }
            Chat.kv(source, e.getKey(), e.getValue() + " cells");
        }
    }

    // ------------------------------------------------------------------- place

    private static int place(CommandContext<CommandSourceStack> ctx, String options) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "schem place",
                () -> place(ctx, source, options));
    }

    /**
     * Put a file's building on the plot under the caller.
     *
     * <p>The plot is emptied first, after a copy of what stood there is saved as a
     * schematic: a plot is one building, and a paste over the last attempt that
     * left its taller parts standing would export both. {@code keep} pastes over
     * what is there instead.
     *
     * <p>The plot's settings are then made to describe what was placed. Levels are
     * a stride of six, so a building's height gives its floors, and whatever is
     * left above the last whole level becomes a top, which is the one part free to
     * be any height.
     */
    private static int place(CommandContext<CommandSourceStack> ctx,
                             CommandSourceStack source, String options)
            throws IOException {
        String name = StringArgumentType.getString(ctx, "file");
        Layout.Plot plot = CommandSupport.plotUnder(source,
                "Name the plot: /lcdev at <plot> lcdev schem place <file>");
        if (plot == null) {
            return 0;
        }
        if (plot.row() == null) {
            Chat.fail(source, "The front desk holds settings, not a building",
                    plot.id(), "Place it on a plot of a row, as in building/1x1/0");
            return 0;
        }
        Set<String> words = new HashSet<>();
        int lift = 0;
        Integer cellars = null;
        for (String word : options.trim().split("\\s+")) {
            if (word.isEmpty()) {
                continue;
            }
            try {
                if (word.startsWith("y=")) {
                    lift = Integer.parseInt(word.substring(2));
                    continue;
                }
                if (word.startsWith("cellars=")) {
                    cellars = Integer.parseInt(word.substring(8));
                    continue;
                }
            } catch (NumberFormatException e) {
                Chat.fail(source, "That option does not hold a number", word, null);
                return 0;
            }
            if (!Set.of("corner", "keep", "missing").contains(word)) {
                Chat.fail(source, "That is not an option", word,
                        "corner, keep, missing, y=<blocks up> and cellars=<levels>");
                return 0;
            }
            words.add(word);
        }
        if (lift < 0 || (cellars != null && cellars < 0)) {
            Chat.fail(source, "y and cellars cannot be negative", options, null);
            return 0;
        }

        Path file = resolve(source, name);
        Schematics.Loaded loaded = file == null ? null : load(source, file);
        if (loaded == null) {
            return 0;
        }
        BlockVolume volume = loaded.volume();
        Fit fit = Fit.of(volume.sizeX, volume.height(), volume.sizeZ);
        describe(loaded, fit);
        if (!loaded.unknown().isEmpty() && !words.contains("missing")) {
            Chat.fail(source, "The file names blocks this game does not have",
                    loaded.unknown().size() + " of them, "
                            + String.join(", ", loaded.unknown().keySet().stream()
                                    .limit(5).toList()),
                    "Change them in the file, or add `missing` to place the rest "
                            + "and leave those cells empty");
            return 0;
        }
        int plotX = plot.width() * 16;
        int plotZ = plot.height() * 16;
        if (volume.sizeX > plotX || volume.sizeZ > plotZ) {
            Chat.fail(source, "The building is larger than the plot",
                    volume.sizeX + " by " + volume.sizeZ + " on a plot of " + plotX
                            + " by " + plotZ,
                    fit.row() == null ? "It is wider than ten chunks, the largest "
                            + "multibuilding Lost Cities places"
                            : "It fits a plot of " + fit.row() + ". /lcdev workshop "
                            + "grow " + fit.row() + " 1 lays one out");
            return 0;
        }
        ServerLevel level = source.getLevel();
        if (Boundaries.BASE + lift + volume.sizeY > level.getMaxBuildHeight()) {
            Chat.fail(source, "The building is taller than the world",
                    volume.sizeY + " high, " + lift + " up", null);
            return 0;
        }

        JsonObject settings = SettingsStore.load(source.getServer(), plot.id());
        int stood = Boundaries.highestIn(level, plot) - Boundaries.BASE + 1;
        Path backup = null;
        int cleared = 0;
        if (stood > 0) {
            String stem = plot.id().replace('/', '_') + "-"
                    + java.time.LocalDateTime.now().format(
                            java.time.format.DateTimeFormatter
                                    .ofPattern("yyyyMMdd-HHmmss"));
            backup = Folders.backups().resolve("plots").resolve(stem + ".schem");
            // A script pastes twice inside a second, and the second copy would
            // be written over the first, which is the one worth having.
            for (int n = 2; java.nio.file.Files.exists(backup); n++) {
                backup = Folders.backups().resolve("plots").resolve(
                        stem + "-" + n + ".schem");
            }
            Schematics.writeSponge(backup, BlockVolume.capture(level,
                    new BlockPos(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                    plotX, stood, plotZ));
            if (!words.contains("keep")) {
                cleared = PlotVolume.clear(level, plot,
                        Boundaries.topOf(level, plot, settings));
            }
        }

        int offX = words.contains("corner") ? 0 : (plotX - volume.sizeX) / 2;
        int offZ = words.contains("corner") ? 0 : (plotZ - volume.sizeZ) / 2;
        int placed = volume.place(level, new BlockPos(plot.blockMinX() + offX,
                Boundaries.BASE + lift, plot.blockMinZ() + offZ));

        JsonObject changed = describeTo(settings, plot,
                Boundaries.highestIn(level, plot) - Boundaries.BASE + 1, cellars);
        if (changed.size() > 0) {
            SettingsStore.save(source.getServer(), plot.id(), plot.row(), settings);
        }
        // What the plot is compared with from here on: /lcdev diff, and the
        // changes an export lists.
        Baselines.save(source.getServer(), level, plot, "schem place", name);

        if (Reply.capturing()) {
            Reply.data("plot", plot.id());
            Reply.data("placed", placed);
            Reply.data("cleared", cleared);
            JsonArray offset = new JsonArray();
            offset.add(offX);
            offset.add(lift);
            offset.add(offZ);
            Reply.data("offset", offset);
            Reply.data("settings", changed);
            if (backup != null) {
                Reply.data("backup", backup.toString());
            }
        }
        Chat.header(source, "Placed", plot.id());
        Chat.kv(source, "file", name + ", " + loaded.format());
        Chat.kv(source, "blocks", String.valueOf(placed));
        Chat.kv(source, "at", "~" + offX + " ~" + lift + " ~" + offZ + " from the "
                + "plot's corner");
        for (String key : changed.keySet()) {
            Chat.kv(source, "set " + key, changed.get(key).toString());
        }
        if (backup != null) {
            Chat.path(source, "what stood there", backup.toString());
        }
        unknown(source, loaded);
        return 1;
    }

    /**
     * Make a plot's settings describe a building {@code height} blocks tall, and
     * return the keys that were set.
     *
     * <p>Only the keys the plot's row has. A building takes floors and cellars; a
     * street takes a height; some rows take none of them and are left alone.
     */
    private static JsonObject describeTo(JsonObject settings, Layout.Plot plot,
                                         int height, @Nullable Integer cellars) {
        JsonObject changed = new JsonObject();
        if (height <= 0) {
            return changed;
        }
        if (Settings.field(plot.row(), "floors") != null) {
            int levels = levelsFor(height);
            int below = cellars != null ? cellars
                    : Math.max(0, Json.intOf(settings, "cellars", 0));
            below = Math.min(below, levels - 1);
            changed.addProperty("cellars", below);
            changed.addProperty("floors", levels - 1 - below);
            // Whatever roofs the plot held before belong to what stood there.
            settings.remove("tops");
        } else if (Settings.field(plot.row(), "height") != null) {
            changed.addProperty("height", height);
        }
        for (String key : changed.keySet()) {
            settings.add(key, changed.get(key));
        }
        return changed;
    }

    // -------------------------------------------------------------------- save

    private static int save(CommandContext<CommandSourceStack> ctx, boolean replace) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "schem save", () -> {
            String name = StringArgumentType.getString(ctx, "name");
            Layout.Plot plot = CommandSupport.plotUnder(source,
                    "Name the plot: /lcdev at <plot> lcdev schem save <name>");
            if (plot == null) {
                return 0;
            }
            if (!name.toLowerCase(Locale.ROOT).endsWith(".schem")) {
                name = name + ".schem";
            }
            Path file = Folders.inside(Folders.schematics(), name);
            if (file == null) {
                Chat.fail(source, "That name leaves the schematics folder", name, null);
                return 0;
            }
            if (Files.exists(file) && !replace) {
                Chat.fail(source, "There is already a file with that name",
                        file.toString(), "Add `replace` to write over it");
                return 0;
            }
            ServerLevel level = source.getLevel();
            int height = Boundaries.highestIn(level, plot) - Boundaries.BASE + 1;
            if (height <= 0) {
                Chat.fail(source, "The plot is empty", plot.id(), null);
                return 0;
            }
            BlockVolume volume = BlockVolume.capture(level, new BlockPos(
                    plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                    plot.width() * 16, height, plot.height() * 16);
            Schematics.writeSponge(file, volume);
            Reply.data("plot", plot.id());
            Reply.data("file", file.toString());
            Reply.data("blocks", volume.solid());
            JsonArray size = new JsonArray();
            size.add(volume.sizeX);
            size.add(volume.sizeY);
            size.add(volume.sizeZ);
            Reply.data("size", size);
            Chat.header(source, "Saved", plot.id());
            Chat.kv(source, "size", volume.sizeX + " by " + volume.sizeY + " by "
                    + volume.sizeZ);
            Chat.kv(source, "blocks", String.valueOf(volume.solid()));
            Chat.path(source, "file", file.toString());
            return 1;
        });
    }
}
