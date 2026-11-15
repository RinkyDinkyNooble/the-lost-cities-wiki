package com.rinkynooble.lostcitiesdevtool.workshop;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.schem.BlockVolume;
import com.rinkynooble.lostcitiesdevtool.schem.Diff;
import com.rinkynooble.lostcitiesdevtool.schem.Schematics;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A plot as it stood when it was last filled by an import or a paste.
 *
 * <p>An export is the whole building, and what its reader wants is the handful of
 * cells a person changed. The only thing that knows what the building was before
 * they touched it is the world at the moment it was put down, so that moment is
 * kept: one schematic a plot, beside the plot's settings, in the world's folder so
 * it travels with the world.
 *
 * <p>Read from the world after the paste and not taken from the asset, so it holds
 * what the game made of the asset: a command block already stilled, a block entity
 * with every key the game adds. Compared with a later reading of the same plot,
 * only what somebody did since is left.
 */
public final class Baselines {

    /** The most changed cells a plot lists in an export's {@code changes.json}. */
    private static final int LISTED = 5000;

    private Baselines() {
    }

    private static Path fileOf(MinecraftServer server, String plotId) {
        return Folders.world(server).resolve("baselines")
                .resolve(plotId.replace('/', '_') + ".schem");
    }

    public static boolean exists(MinecraftServer server, String plotId) {
        return Files.isRegularFile(fileOf(server, plotId));
    }

    /** Beside the schematic: when the plot was filled, by what, and from what. */
    private static Path infoOf(MinecraftServer server, String plotId) {
        return Folders.world(server).resolve("baselines")
                .resolve(plotId.replace('/', '_') + ".json");
    }

    /**
     * Keep what stands on a plot now as what it is compared with from here on.
     *
     * @param by   the command that filled it: {@code import} or {@code schem place}
     * @param from the asset or the file it was filled from
     */
    public static void save(MinecraftServer server, ServerLevel level,
                            Layout.Plot plot, String by, String from)
            throws IOException {
        int stood = Boundaries.highestIn(level, plot) - Boundaries.BASE + 1;
        if (stood <= 0) {
            forget(server, plot.id());
            return;
        }
        Schematics.writeSponge(fileOf(server, plot.id()), capture(level, plot, stood));
        // An export reaches its reader days after the design it came from has
        // moved on, and "which version was this" was the first trap every time.
        JsonObject info = new JsonObject();
        info.addProperty("filled", java.time.OffsetDateTime.now()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        info.addProperty("filledBy", by);
        info.addProperty("filledFrom", from);
        Files.writeString(infoOf(server, plot.id()), Json.COMPACT.toJson(info) + "\n",
                StandardCharsets.UTF_8);
    }

    /** When a plot was filled, by what and from what, or an empty object. */
    public static JsonObject info(MinecraftServer server, String plotId) {
        try {
            return com.google.gson.JsonParser.parseString(Files.readString(
                    infoOf(server, plotId), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            // A baseline kept by an earlier build has no such file beside it.
            return new JsonObject();
        }
    }

    public static void forget(MinecraftServer server, String plotId)
            throws IOException {
        Files.deleteIfExists(fileOf(server, plotId));
        Files.deleteIfExists(infoOf(server, plotId));
    }

    /** Every plot's, for a workshop that has been emptied. */
    public static void forgetAll(MinecraftServer server) throws IOException {
        for (Layout.Plot plot : Layout.plots()) {
            forget(server, plot.id());
        }
    }

    private static BlockVolume capture(ServerLevel level, Layout.Plot plot, int height) {
        return BlockVolume.capture(level,
                new BlockPos(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()),
                plot.width() * 16, height, plot.height() * 16);
    }

    /**
     * What changed on a plot since it was filled, or null where nothing was kept.
     *
     * <p>Compared over the taller of the two, so a storey added on top and a roof
     * taken off both show.
     */
    @Nullable
    public static List<Diff.Cell> changes(MinecraftServer server, ServerLevel level,
                                          Layout.Plot plot) throws IOException {
        Path file = fileOf(server, plot.id());
        if (!Files.isRegularFile(file)) {
            return null;
        }
        BlockVolume was = Schematics.read(file, BlockVolume.lookup(level)).volume();
        int stood = Boundaries.highestIn(level, plot) - Boundaries.BASE + 1;
        int height = Math.max(was.sizeY, Math.max(1, stood));
        BlockVolume before = was.within(was.sizeX, height, was.sizeZ, 0, 0, 0);
        return Diff.between(before, capture(level, plot, height), false);
    }

    /**
     * Write {@code changes.json} into an exported pack: for each plot the export
     * read, the cells that are not as they were imported or pasted.
     *
     * @param only one plot's id, or null for every plot
     * @return the file and the number of changed cells, or null when no plot has
     *         anything kept to compare with
     */
    @Nullable
    public static Written write(MinecraftServer server, ServerLevel level, Path root,
                                @Nullable String only) throws IOException {
        JsonArray plots = new JsonArray();
        JsonArray without = new JsonArray();
        int total = 0;
        for (Layout.Plot plot : Layout.plots()) {
            if (plot.row() == null || (only != null && !only.equals(plot.id()))
                    || !SettingsStore.exists(server, plot.id())) {
                continue;
            }
            List<Diff.Cell> cells = changes(server, level, plot);
            if (cells == null) {
                without.add(plot.id());
                continue;
            }
            JsonObject o = new JsonObject();
            o.addProperty("plot", plot.id());
            o.addProperty("name", Json.string(SettingsStore.load(server, plot.id()),
                    "name", ""));
            info(server, plot.id()).entrySet()
                    .forEach(e -> o.add(e.getKey(), e.getValue()));
            JsonObject summary = Diff.summary(cells, LISTED);
            summary.entrySet().forEach(e -> o.add(e.getKey(), e.getValue()));
            o.add("notes", Notes.inBox(server, level, new BlockPos(plot.blockMinX(),
                    Boundaries.BASE, plot.blockMinZ()), plot.width() * 16,
                    level.getMaxBuildHeight() - Boundaries.BASE, plot.height() * 16));
            plots.add(o);
            total += cells.size();
        }
        if (plots.isEmpty()) {
            return null;
        }
        JsonObject doc = new JsonObject();
        doc.addProperty("format", "lcdev-changes");
        doc.addProperty("about", "Each plot as it stands against how it stood when "
                + "an import or a paste last filled it. Compared whole: the block, "
                + "every property of its state, and all of a block entity's data, "
                + "so a container that was filled, emptied or opened is a cell of "
                + "kind `tag`. A plot in `noBaseline` was filled before that was "
                + "kept and is not compared at all. x is east, y is up from the "
                + "plot's first layer, z is south, as in /lcdev at. byLevel counts "
                + "by y / 6.");
        doc.addProperty("changed", total);
        doc.add("plots", plots);
        doc.add("noBaseline", without);
        Path file = root.resolve("changes.json");
        Files.writeString(file, Json.PRETTY.toJson(doc) + "\n", StandardCharsets.UTF_8);
        return new Written(file, total, plots.size());
    }

    /** What {@link #write} wrote. */
    public record Written(Path file, int changed, int plots) {
    }
}
