package com.rinkynooble.lostcitiesdevtool.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.core.Finding;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.validate.ValidationListener;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

import java.util.Arrays;
import java.util.List;

/** {@code /lcdev findings}: the load check's answer, asked for rather than logged. */
public final class FindingsCommand {

    private FindingsCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("findings")
                        .requires(s -> s.hasPermission(2))
                        .executes(ctx -> findings(ctx, ""))
                        .then(Commands.argument("namespaces",
                                        StringArgumentType.greedyString())
                                .executes(ctx -> findings(ctx, StringArgumentType
                                        .getString(ctx, "namespaces"))))));
    }

    /**
     * What the load check found the last time the datapacks were read.
     *
     * <p>The check runs as the server starts and after every reload, and until now
     * said what it found in the log and nowhere else.
     */
    private static int findings(CommandContext<CommandSourceStack> ctx,
                                String namespaces) {
        CommandSourceStack source = ctx.getSource();
        ValidationListener.Last last = ValidationListener.last();
        if (last == null) {
            Chat.fail(source, "The load check has not run", null,
                    "It runs when the datapacks are read. /reload runs it again");
            return 0;
        }
        // Named namespaces keep only their own files' findings. The check reads
        // every pack that is loaded, Lost Cities' own included, and its own
        // palettes have findings a pack's author can do nothing about.
        List<String> wanted = Arrays.stream(namespaces.trim().split("\\s+"))
                .filter(w -> !w.isEmpty()).toList();
        List<Finding> found = wanted.isEmpty() ? last.findings()
                : last.findings().stream().filter(f -> wanted.stream()
                        .anyMatch(w -> f.file().startsWith(w + ":"))).toList();
        Reply.data("checked", last.checked());
        Reply.data("files", last.files());
        Reply.data("findingsInAll", last.findings().size());
        Reply.findings(found);
        Chat.header(source, "Load check", last.files() + " files"
                + (wanted.isEmpty() ? "" : ", findings of " + String.join(", ", wanted)));
        if (!last.checked()) {
            Chat.warn(source, "validateOnLoad is off, so nothing was checked.");
            return 0;
        }
        long errors = found.stream()
                .filter(f -> f.severity() == Finding.Severity.ERROR).count();
        Chat.kv(source, "errors", String.valueOf(errors));
        Chat.kv(source, "warnings", String.valueOf(found.size() - errors));
        for (Finding f : found) {
            if (f.severity() == Finding.Severity.ERROR) {
                Chat.fail(source, f.message(), f.location(), f.fix());
            } else {
                Chat.warn(source, f.message());
                Chat.note(source, f.location() + "  " + f.fix());
            }
        }
        return errors == 0 ? 1 : 0;
    }
}
