package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.workshop.Notes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;

/**
 * {@code /lcdev note}: words left on a block for whoever reads the build next.
 *
 * <p>{@code note <text>} goes on the block the player is looking at. Run with no
 * player, from the console or under {@code execute positioned}, it goes on the
 * block the command stands on. {@code note list} shows them, {@code note clear}
 * takes the one looked at away and {@code note clear all} every one in the
 * dimension. {@code look}, {@code diff} and an export hand them on.
 */
public final class NoteCommand {

    /** How far a player may be from the block they are pointing at. */
    private static final double REACH = 32.0;

    private NoteCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("note")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.literal("list").executes(NoteCommand::list))
                        .then(Commands.literal("clear")
                                .executes(ctx -> clear(ctx, false))
                                .then(Commands.literal("all")
                                        .executes(ctx -> clear(ctx, true))))
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(NoteCommand::put))));
    }

    /** The block a player points at, or the block the command stands on. */
    private static BlockPos target(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player != null && player.pick(REACH, 0.0f, false)
                instanceof BlockHitResult hit
                && !player.level().getBlockState(hit.getBlockPos()).isAir()) {
            return hit.getBlockPos();
        }
        return BlockPos.containing(source.getPosition());
    }

    private static int put(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "note", () -> {
            String text = StringArgumentType.getString(ctx, "text").trim();
            BlockPos pos = target(source);
            ServerLevel level = source.getLevel();
            Notes.put(source.getServer(), level, pos, text);
            Reply.data("x", pos.getX());
            Reply.data("y", pos.getY());
            Reply.data("z", pos.getZ());
            Reply.data("text", text);
            Chat.header(source, "Noted", pos.getX() + " " + pos.getY() + " "
                    + pos.getZ());
            Chat.kv(source, "on", String.valueOf(level.getBlockState(pos).getBlock()
                    .getName().getString()));
            Chat.note(source, "/lcdev look, /lcdev diff and /lcdev export hand it on. "
                    + "/lcdev note clear, looking at it, takes it away.");
            return 1;
        });
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "note list", () -> {
            ServerLevel level = source.getLevel();
            JsonArray notes = Notes.all(source.getServer(), level);
            Reply.data("dimension", String.valueOf(level.dimension().location()));
            Reply.data("notes", notes);
            Chat.header(source, "Notes", notes.size()
                    + " in this dimension");
            for (JsonElement e : notes) {
                JsonObject note = e.getAsJsonObject();
                Chat.kv(source, note.get("x").getAsInt() + " " + note.get("y").getAsInt()
                        + " " + note.get("z").getAsInt(), note.get("text").getAsString());
            }
            return 1;
        });
    }

    private static int clear(CommandContext<CommandSourceStack> ctx, boolean all) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "note clear", () -> {
            ServerLevel level = source.getLevel();
            if (all) {
                int had = Notes.clear(source.getServer(), level);
                Reply.data("cleared", had);
                Chat.header(source, "Notes cleared", String.valueOf(had));
                return 1;
            }
            BlockPos pos = target(source);
            if (!Notes.remove(source.getServer(), level, pos)) {
                Chat.fail(source, "There is no note on that block",
                        pos.getX() + " " + pos.getY() + " " + pos.getZ(),
                        "/lcdev note list shows where they are");
                return 0;
            }
            Reply.data("cleared", 1);
            Chat.header(source, "Note cleared", pos.getX() + " " + pos.getY() + " "
                    + pos.getZ());
            return 1;
        });
    }
}
