package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.workshop.Attribution;
import com.rinkynooble.lostcitiesdevtool.workshop.Importer;
import com.rinkynooble.lostcitiesdevtool.core.Licence;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * {@code /lcdev import <worldstyle>}: a loaded pack, pasted into the workshop.
 *
 * <p>The pack has to be loaded with the world, which is what makes this work at all:
 * the import reads the assets the server already has, so the mod's own built-in
 * content and every datapack in the world are equally importable with nothing to
 * point at and no files to copy.
 *
 * <p>Block conversions run backwards by default, so a placeholder that an export
 * turned into a real block comes back as the placeholder. {@code keep} leaves the
 * real blocks alone.
 */
public class ImportCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("import")
                        .requires(s -> s.hasPermission(2))
                        .executes(ImportCommand::list)
                        .then(Commands.argument("worldstyle",
                                ResourceLocationArgument.id())
                                // suggestResource, not suggest. The plain one
                                // matches a typed prefix against the whole string
                                // and re-anchors only after an underscore, so
                                // `standard` offers nothing for
                                // `lostcities:standard` while `everywhere` does
                                // offer `lostcities:standard_everywhere`. That is
                                // the same namespace-versus-path confusion the
                                // argument type below already fixed for parsing,
                                // left unfixed for completion. suggestResource
                                // matches the namespace or the path, which is how
                                // every resource argument in the game behaves.
                                .suggests((c, b) -> SharedSuggestionProvider
                                        .suggestResource(Importer.worldStyleIds(
                                                c.getSource().getServer()), b))
                                .executes(ctx -> run(ctx, true, false))
                                .then(Commands.literal("run")
                                        .executes(ctx -> run(ctx, true, true))
                                        .then(Commands.literal("keep")
                                                .executes(ctx -> run(ctx, false, true))))
                                .then(Commands.literal("keep")
                                        .executes(ctx -> run(ctx, false, false))
                                        .then(Commands.literal("run")
                                                .executes(ctx -> run(ctx, false, true)))))));
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        Chat.header(source, "World styles loaded");
        for (String name : Importer.worldStyles(source.getServer())) {
            Chat.kv(source, name, "");
        }
        Chat.note(source, "/lcdev import <name> pastes one into the workshop.");
        return 1;
    }

    /**
     * The world style the typed name meant.
     *
     * <p>A resource location argument rather than a string, because a string
     * argument stops at the colon: {@code lostcities:standard} was a parse error
     * unless it was quoted, which is not a thing anybody should have to know.
     *
     * <p>The cost is that a bare name arrives here as {@code minecraft:} something,
     * since that is the namespace a resource location defaults to. So a name with
     * no namespace of its own is matched against what is loaded: the mod's own
     * {@code lostcities:} first, which is the rule the format itself uses for a bare
     * reference, then any single pack that has it.
     */
    private static String resolve(CommandSourceStack source, ResourceLocation typed) {
        List<String> loaded = Importer.worldStyles(source.getServer());
        String asked = typed.toString();
        if (loaded.contains(asked)) {
            return asked;
        }
        if ("minecraft".equals(typed.getNamespace())) {
            String bare = typed.getPath();
            String lostcities = "lostcities:" + bare;
            if (loaded.contains(lostcities)) {
                return lostcities;
            }
            List<String> matches = loaded.stream()
                    .filter(n -> n.endsWith(":" + bare)).toList();
            if (matches.size() == 1) {
                return matches.get(0);
            }
            if (matches.size() > 1) {
                Chat.warn(source, bare + " is in " + matches.size() + " packs: "
                        + String.join(", ", matches) + ". Name the one you mean.");
            }
        }
        return asked;
    }

    private static int run(CommandContext<CommandSourceStack> ctx, boolean reverse,
                           boolean autoRun) {
        CommandSourceStack source = ctx.getSource();
        // Guarded because an import walks somebody else's data and will meet shapes
        // this code did not expect. Saying which one is the difference between a
        // bug report and a shrug.
        return CommandSupport.guarded(source, "import",
                () -> run(ctx, source, reverse, autoRun));
    }

    private static int run(CommandContext<CommandSourceStack> ctx,
                           CommandSourceStack source, boolean reverse,
                           boolean autoRun) {
        String name = resolve(source, ResourceLocationArgument
                .getId(ctx, "worldstyle"));
        ServerLevel workshop = CommandSupport.workshop(source);
        if (workshop == null) {
            return 0;
        }

        long started = System.currentTimeMillis();
        Importer.Result result;
        try {
            result = Importer.run(source.getServer(), workshop, name, reverse, autoRun);
        } catch (IOException e) {
            Chat.fail(source, "The import could not run", name,
                    String.valueOf(e.getMessage()));
            return 0;
        }
        long took = System.currentTimeMillis() - started;

        if (Reply.capturing()) {
            Reply.data("worldStyle", result.worldStyle());
            Reply.data("assets", result.assets());
            Reply.data("plots", result.plots());
            Reply.data("blocks", result.blocks());
            Reply.data("conversionsReversed", reverse);
            Reply.data("unpinned", result.unpinned());
            Reply.data("leftover", result.leftover());
            Reply.data("ms", took);
            JsonObject grown = new JsonObject();
            result.grown().forEach(grown::addProperty);
            Reply.data("rowsGrown", grown);
        }

        Chat.header(source, "Imported", result.worldStyle());
        Chat.kv(source, "assets found", String.valueOf(result.assets()));
        Chat.kv(source, "plots filled", String.valueOf(result.plots()));
        Chat.kv(source, "blocks placed", String.valueOf(result.blocks()));
        Chat.kv(source, "conversions", reverse ? "reversed" : "left as written");
        Chat.kv(source, "took", took + " ms");
        if (!result.grown().isEmpty()) {
            int widest = 0;
            for (Map.Entry<String, Integer> e : result.grown().entrySet()) {
                widest = Math.max(widest, e.getValue());
            }
            Chat.kv(source, "rows grown", result.grown().size()
                    + ", the largest to " + widest + " plots");
        }
        if (result.unpinned() > 0) {
            Chat.kv(source, "unpinned buildings", result.unpinned()
                    + ", shown as their alternatives stacked");
            Chat.note(source, "Those pin no floor count: the profile decides how tall "
                    + "they are and the parts are a bag the generator draws from. The "
                    + "plot shows what they can be made of, and pinFloors is false so "
                    + "the export will not invent a count.");
        }
        licences(source, result);
        for (String warning : result.warnings()) {
            Chat.warn(source, warning);
        }
        if (result.leftover() > 0) {
            Chat.warn(source, result.leftover() + " plots this import did not touch "
                    + "already hold something, and an export writes them out too.");
            Chat.note(source, "That is usually a city imported earlier. "
                    + "/lcdev workshop clear empties the workshop, and takes a "
                    + "backup before it does.");
        }
        Chat.note(source, "Every plot filled has settings that would export it back.");
        return 1;
    }

    /**
     * What the authors of what was just taken in said about it.
     *
     * <p>One block per namespace that states something, because a namespace is one
     * author's asset set. Namespaces that state nothing share a single block: a
     * pack inheriting from the mod's own content brings {@code lostcities} along
     * with it every time, and a screenful of separate notices about it is how a
     * message stops being read.
     */
    private static void licences(CommandSourceStack source, Importer.Result result) {
        for (Attribution.Stated stated : result.licences()) {
            Chat.header(source, "Licence", stated.namespace());
            List<String> shown = stated.summary().shown();
            Chat.kv(source, "states", shown.isEmpty() ? "" : shown.get(0));
            for (int i = 1; i < shown.size(); i++) {
                Chat.quote(source, shown.get(i));
            }
            if (stated.summary().more() > 0) {
                // Counted rather than elided. "19 more lines" says whether this is
                // a permissive licence or the whole GPL; an ellipsis says neither.
                int more = stated.summary().more();
                Chat.kv(source, "and", more + (more == 1 ? " more line"
                        : " more lines")
                        + (stated.summary().truncated()
                        ? ", in the first 64 KB of a longer file" : ""));
            }
            Chat.path(source, "file", stated.where());
        }
        List<String> none = result.unlicensed();
        if (none.isEmpty()) {
            return;
        }
        Chat.header(source, "Licence", "none found");
        Chat.kv(source, "namespaces", String.join(", ", none));
        // Both places, named. If somebody does have a licence and it is not being
        // found, this line is the only thing that tells them why.
        Chat.kv(source, "looked", none.size() == 1
                ? Licence.pathIn(none.get(0))
                : "data/<namespace>/" + Licence.PATH);
        Chat.quote(source, "and the pack root");
        // Not "all rights reserved" as a finding, and not the word illegal. A
        // missing file is weak evidence: plenty of packs state their terms on a
        // project page and ship nothing. A determination about somebody's work
        // printed by a tool is one that can be wrong with their name on it.
        //
        // No namespace is special, including lostcities. A datapack can override
        // anything in any namespace, so content sitting under a namespace says
        // nothing about who wrote it or under what terms: the mod's own namespace
        // may hold somebody else's overrides, licensed differently. Naming a
        // namespace's usual licence here would therefore be a guess dressed as a
        // fact. Report what was found and point at where terms actually live.
        Chat.prose(source, "Copyright is automatic, so nothing being stated is not "
                + "the same as nothing being reserved. Treat it as all rights "
                + "reserved unless the author says otherwise. Check the pack's own "
                + "project page, repository or other official sources, and ask the "
                + "author before redistributing.");
    }
}
