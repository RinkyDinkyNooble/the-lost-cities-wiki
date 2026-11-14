package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Catalogue;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.workshop.Boundaries;
import com.rinkynooble.lostcitiesdevtool.workshop.SettingsStore;
import com.rinkynooble.lostcitiesdevtool.workshop.Workshop;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * What the workshop commands all have to establish before they can do anything.
 *
 * <p>Each of these was written out at every command that needed it, seven times for
 * the loaded check and six for the plot under the caller, and the copies drifted:
 * none of the plot lookups asked which dimension the caller was in.
 */
final class CommandSupport {

    private CommandSupport() {
    }

    /** The workshop dimension, or null with the failure already reported. */
    @Nullable
    static ServerLevel workshop(CommandSourceStack source) {
        ServerLevel level = Workshop.level(source.getServer());
        if (level == null) {
            Chat.fail(source, "The workshop dimension is not loaded",
                    String.valueOf(Workshop.DIMENSION.location()),
                    "It ships with this mod as a built-in datapack. If it is missing, "
                            + "the mod's own resources did not load");
        }
        return level;
    }

    /** Whether the caller stands in the workshop, as opposed to any other level. */
    static boolean inWorkshop(CommandSourceStack source) {
        return source.getLevel().dimension().equals(Workshop.DIMENSION);
    }

    /**
     * The plot under the caller, or null with the reason already reported.
     *
     * <p><b>Only inside the workshop.</b> A plot is a place in that dimension, and
     * the same x and z anywhere else is somebody's world. Asked from the overworld,
     * {@code plot hide} cleared a ring of blocks from the floor of the world to the
     * build limit, {@code plot show} built glass into it, and {@code plot set} wrote
     * to whichever plot shared the coordinates. The console stands at the overworld
     * spawn, which is usually over the front desk's.
     *
     * @param fix what to do about standing on walkway, which differs by command
     */
    @Nullable
    static Layout.Plot plotUnder(CommandSourceStack source, String fix) {
        if (!inWorkshop(source)) {
            notInWorkshop(source);
            return null;
        }
        BlockPos pos = BlockPos.containing(source.getPosition());
        Layout.Plot plot = Layout.at(Layout.plots(), pos.getX(), pos.getZ());
        if (plot == null) {
            Chat.fail(source, "You are not standing on a plot",
                    pos.getX() + "," + pos.getZ(), fix);
        }
        return plot;
    }

    /** The same, with nothing reported, for tab completion. */
    @Nullable
    static Layout.Plot plotUnderQuietly(CommandSourceStack source) {
        if (!inWorkshop(source)) {
            return null;
        }
        BlockPos pos = BlockPos.containing(source.getPosition());
        return Layout.at(Layout.plots(), pos.getX(), pos.getZ());
    }

    /** The refusal every plot command gives outside the workshop. */
    static void notInWorkshop(CommandSourceStack source) {
        Chat.fail(source, "You are not in the workshop",
                String.valueOf(source.getLevel().dimension().location()),
                "Plots exist only in the workshop dimension. /lcdev workshop go "
                        + "takes you there");
    }

    /** The player running this, or null with the reason already reported. */
    @Nullable
    static ServerPlayer player(CommandSourceStack source, String why) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            Chat.fail(source, why, null,
                    "Run it in game rather than from the console or RCON");
        }
        return player;
    }

    /** A row's class as {@code catalogue.json} spells it: single, part-list, selector. */
    static String rowClass(Catalogue.Row row) {
        return row.kind().name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * A plot as numbers: where it is, how large, and where its levels fall.
     *
     * <p>Every height is counted from the plot's origin, the block {@code at} stands
     * a command on, so a level's {@code y} is the {@code ~y} to build it at.
     * {@code height} is how many layers up the highest block standing there reaches,
     * and 0 means the plot is empty.
     *
     * <p>The levels come from the plot's settings, so they are where an export will
     * cut and not where anything was built. Settings that cannot be read leave them
     * out and say why, since a guess at them would be read as fact.
     */
    static JsonObject describe(MinecraftServer server, ServerLevel workshop,
                               Layout.Plot plot) {
        JsonObject o = new JsonObject();
        o.addProperty("id", plot.id());
        o.addProperty("dimension", String.valueOf(Workshop.DIMENSION.location()));
        JsonObject origin = new JsonObject();
        origin.addProperty("x", plot.blockMinX());
        origin.addProperty("y", Boundaries.BASE);
        origin.addProperty("z", plot.blockMinZ());
        o.add("origin", origin);
        o.addProperty("chunksX", plot.width());
        o.addProperty("chunksZ", plot.height());
        o.addProperty("sizeX", plot.width() * 16);
        o.addProperty("sizeZ", plot.height() * 16);
        o.addProperty("stride", Boundaries.STRIDE);
        o.addProperty("height", Boundaries.highestIn(workshop, plot)
                - Boundaries.BASE + 1);
        o.addProperty("settingsFile", SettingsStore.pathOf(server, plot.id()).toString());
        o.addProperty("hasSettings", SettingsStore.exists(server, plot.id()));
        if (plot.row() != null) {
            o.addProperty("row", plot.row().id());
            o.addProperty("index", plot.index());
            o.addProperty("plotsInRow", Layout.plotsIn(plot.row()));
            o.addProperty("key", plot.row().key());
            o.addProperty("class", rowClass(plot.row()));
            o.addProperty("compilesInto", plot.row().cityStyleScoped()
                    ? "citystyle" : "worldstyle");
            if (plot.row().dead() != null) {
                o.addProperty("dead", plot.row().dead());
            }
            try {
                JsonArray levels = new JsonArray();
                for (Boundaries.Line line : Boundaries.of(
                        SettingsStore.load(server, plot.id()))) {
                    JsonObject l = new JsonObject();
                    l.addProperty("y", line.y() - Boundaries.BASE);
                    l.addProperty("label", line.label());
                    l.addProperty("kind", line.kind().name().toLowerCase(Locale.ROOT));
                    levels.add(l);
                }
                o.add("levels", levels);
            } catch (IOException e) {
                o.addProperty("levelsUnreadable", String.valueOf(e.getMessage()));
            }
        }
        return o;
    }

    /**
     * A source that hands every line sent to it to {@code to} and to nobody else.
     *
     * <p>For running a command whose answer is wanted as data. It does not inform
     * admins: the lines are already being kept, and a vanilla command would
     * otherwise write them to the log and to every operator as well.
     */
    static CommandSource capture(Consumer<String> to) {
        return new CommandSource() {
            @Override
            public void sendSystemMessage(Component component) {
                to.accept(component.getString());
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
    }

    /** The body of a command, which may throw. */
    @FunctionalInterface
    interface Body {
        int run() throws Exception;
    }

    /**
     * Runs a command body and reports what went wrong if it throws.
     *
     * <p>Vanilla catches a command's exception, answers "An unexpected error
     * occurred" and puts the message in hover text that a console, an RCON client
     * and a log line all discard. For a tool whose whole purpose is to say what
     * failed, that is the one answer it must never give.
     */
    static int guarded(CommandSourceStack source, String what, Body body) {
        try {
            return body.run();
        } catch (Exception e) {
            LostCitiesDevTool.LOGGER.error("lcdev: {} failed", what, e);
            Chat.fail(source, "The " + what + " failed",
                    e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                    "The full trace is in the log");
            return 0;
        }
    }
}
