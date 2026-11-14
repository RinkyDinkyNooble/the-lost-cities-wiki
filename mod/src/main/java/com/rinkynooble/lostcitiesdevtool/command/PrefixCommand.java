package com.rinkynooble.lostcitiesdevtool.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.workshop.Boundaries;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The commands that run another command: {@code json}, which answers in a form a
 * program reads, and {@code at}, which runs it on a named plot.
 *
 * <p>Both exist for a caller with no body. Every plot command acts on the plot under
 * the caller, and the console and an RCON client stand at the overworld spawn, so
 * reaching a plot meant looking its chunk up in a file and wrapping the command in
 * {@code execute in ... positioned ...}. And every answer was chat text.
 *
 * <p><b>Each takes the whole inner command as one argument and runs it itself</b>,
 * rather than redirecting to it. A redirect only changes who the command runs as. A
 * command that does not parse, or throws, is answered by the dispatcher's caller to
 * the source the outer command arrived with, so under a redirect the one answer a
 * program most needs, why it failed, would arrive as loose text after the JSON or
 * with no JSON at all.
 */
public final class PrefixCommand {

    private PrefixCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("json")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.argument("command",
                                        StringArgumentType.greedyString())
                                .executes(PrefixCommand::json)))
                .then(Commands.literal("at")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.argument("plot", ResourceLocationArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider
                                        .suggest(Layout.plots().stream()
                                                .map(Layout.Plot::id), builder))
                                .then(Commands.argument("command",
                                                StringArgumentType.greedyString())
                                        .executes(PrefixCommand::at)))));
    }

    // -------------------------------------------------------------------- json

    /**
     * Where the inner command's output goes instead of to the caller.
     *
     * <p>It does not inform admins: the inner command's lines are already in the
     * reply, and a vanilla command would otherwise write them to the log and to
     * every operator as well.
     */
    private static final class Sink implements CommandSource {
        @Override
        public void sendSystemMessage(Component component) {
            Reply.text(component.getString());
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
    }

    private static int json(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String command = StringArgumentType.getString(ctx, "command");
        Reply reply = Reply.begin();
        if (reply == null) {
            Chat.fail(source, "A json command cannot run inside another", command,
                    "Put json first, once: /lcdev json lcdev at <plot> <command>");
            return 0;
        }
        int result = 0;
        try {
            result = source.getServer().getCommands()
                    .performPrefixedCommand(source.withSource(new Sink()), command);
        } finally {
            Reply.end();
        }
        String line = reply.line(command, result);
        source.sendSystemMessage(Component.literal(line));
        return result;
    }

    // ---------------------------------------------------------------------- at

    /**
     * Run a command as if standing on a plot's north-west corner, one block above
     * its floor.
     *
     * <p>That corner is the plot's origin: from it {@code ~ ~ ~} is the first block
     * a building may hold and {@code ~15 ~5 ~15} is the far top corner of the first
     * level of a one-chunk plot, so a relative coordinate is a coordinate inside the
     * plot and a vanilla {@code fill} or {@code setblock} needs no arithmetic.
     *
     * <p>The plot's chunks are loaded first. A vanilla command refuses a position
     * that is not loaded, and nothing keeps the workshop loaded with nobody in it.
     */
    private static int at(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String id = ResourceLocationArgument.getId(ctx, "plot").getPath();
        String command = StringArgumentType.getString(ctx, "command");
        ServerLevel workshop = CommandSupport.workshop(source);
        if (workshop == null) {
            return 0;
        }
        Layout.Plot plot = null;
        for (Layout.Plot p : Layout.plots()) {
            if (p.id().equals(id)) {
                plot = p;
                break;
            }
        }
        if (plot == null) {
            Chat.fail(source, "There is no plot with that name", id,
                    "A plot is its row and a number from 0, as in building/1x1/0. "
                            + "/lcdev workshop rows lists the rows, and "
                            + "/lcdev workshop grow lays out more plots in one");
            return 0;
        }
        for (int cx = plot.cx(); cx < plot.cx() + plot.width(); cx++) {
            for (int cz = plot.cz(); cz < plot.cz() + plot.height(); cz++) {
                workshop.getChunk(cx, cz);
            }
        }
        CommandSourceStack there = source.withLevel(workshop).withPosition(
                new Vec3(plot.blockMinX(), Boundaries.BASE, plot.blockMinZ()));
        return source.getServer().getCommands().performPrefixedCommand(there, command);
    }
}
