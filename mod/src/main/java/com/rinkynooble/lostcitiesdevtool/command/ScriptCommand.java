package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.workshop.Folders;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code /lcdev script <file>}: run a file of commands, one a line, as the caller.
 *
 * <p>A building made of commands is hundreds of them, and a command sent over RCON
 * is a round trip each and at most about fourteen hundred bytes. A file has neither
 * limit. Run under {@code at}, every line stands on the plot's corner, so the file
 * is written in plot coordinates and reused on any plot.
 *
 * <p><b>It stops at the first line that fails</b>, and says which. A building with
 * line 40 missing is not the building, and the lines after it were written assuming
 * it ran. {@code keepgoing} runs them all and lists every failure.
 *
 * <p>A line is failed by its result, zero or less, which is how a command says it
 * did nothing. Blank lines and lines starting with {@code #} are skipped.
 */
public final class ScriptCommand {

    /** More than this is a mistake in what wrote the file, not a building. */
    private static final int MAX_LINES = 200_000;

    /**
     * How deep a script may run scripts. One that runs itself went on until the
     * stack ran out: measured over RCON, the caller got "Error executing ...
     * (java.lang.StackOverflowError)" where the JSON should be, and the server
     * stayed up. From a player the same error is thrown on the server thread with
     * nothing to catch it (read, not measured).
     */
    private static final int MAX_DEPTH = 8;
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    private ScriptCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("script")
                        .requires(s -> s.hasPermission(2))
                        .then(Commands.argument("file", StringArgumentType.string())
                                .executes(ctx -> run(ctx, false))
                                .then(Commands.literal("keepgoing")
                                        .executes(ctx -> run(ctx, true))))));
    }

    private static int run(CommandContext<CommandSourceStack> ctx, boolean keepGoing) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "script", () -> {
            String name = StringArgumentType.getString(ctx, "file");
            Path file = Folders.inside(Folders.scripts(), name);
            if (file == null) {
                Chat.fail(source, "That name leaves the scripts folder", name,
                        "Scripts are read from " + Folders.scripts()
                                + " and nowhere else");
                return 0;
            }
            if (!Files.isRegularFile(file)) {
                Chat.fail(source, "There is no such script", file.toString(), null);
                return 0;
            }
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            if (lines.size() > MAX_LINES) {
                Chat.fail(source, "That script is too long", lines.size() + " lines",
                        "At most " + MAX_LINES);
                return 0;
            }
            if (DEPTH.get() >= MAX_DEPTH) {
                Chat.fail(source, "Scripts are nested too deep", name,
                        "A script may run a script, " + MAX_DEPTH + " deep and no "
                                + "further. One that runs itself ends here");
                return 0;
            }

            int ran = 0;
            int total = 0;
            JsonArray failed = new JsonArray();
            List<String> shown = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i).strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                // This line's own output, kept only to report it if the line fails.
                List<String> said = new ArrayList<>();
                int result;
                DEPTH.set(DEPTH.get() + 1);
                try {
                    result = source.getServer().getCommands().performPrefixedCommand(
                            source.withSource(CommandSupport.capture(said::add)), line);
                } finally {
                    DEPTH.set(DEPTH.get() - 1);
                }
                ran++;
                if (result > 0) {
                    total += result;
                    continue;
                }
                JsonObject o = new JsonObject();
                o.addProperty("line", i + 1);
                o.addProperty("command", line);
                o.addProperty("said", String.join(" ", said));
                failed.add(o);
                if (shown.size() < 8) {
                    shown.add("line " + (i + 1) + ": " + String.join(" ", said));
                }
                if (!keepGoing) {
                    break;
                }
            }

            Reply.data("file", file.toString());
            Reply.data("ran", ran);
            Reply.data("result", total);
            Reply.data("failed", failed);
            if (!failed.isEmpty()) {
                Chat.fail(source, keepGoing
                                ? failed.size() + " lines of the script failed"
                                : "The script stopped at a line that failed",
                        shown.get(0),
                        keepGoing ? null : "Lines after it did not run. `keepgoing` "
                                + "runs every line and lists each failure");
                for (int i = 1; i < shown.size(); i++) {
                    Chat.note(source, shown.get(i));
                }
                return 0;
            }
            Chat.header(source, "Script ran", name);
            Chat.kv(source, "lines", String.valueOf(ran));
            Chat.kv(source, "result", String.valueOf(total));
            return Math.max(1, ran);
        });
    }
}
