package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.rinkynooble.lostcitiesdevtool.chat.Chat;
import com.rinkynooble.lostcitiesdevtool.chat.ProfileKeys;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import com.rinkynooble.lostcitiesdevtool.core.Layout;
import com.rinkynooble.lostcitiesdevtool.core.Reply;
import com.rinkynooble.lostcitiesdevtool.workshop.SettingsStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;

import java.io.IOException;
import java.util.Map;

/**
 * {@code /lcdev profile}: the profile keys the pack's own profile will carry.
 *
 * <p>An export writes a profile beside the pack, and what goes in it is an object
 * called {@code profile} in the front desk's settings file. Until now the only way
 * to put a key there was to open that file and type it, which is the one part of
 * making a pack that could not be done by command.
 *
 * <p>It matters most for a test city. A building is easiest to judge in a city
 * that is all city, with nothing ruined and nothing blown up, and that is five or
 * six profile keys.
 *
 * <p>A key is checked against the keys this Lost Cities version declares. The
 * export files each one under the section the mod reads it from, so a caller names
 * the key and nothing else.
 */
public final class ProfileCommand {

    private static final String OBJECT = "profile";

    private ProfileCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lcdev")
                .then(Commands.literal("profile")
                        .requires(s -> s.hasPermission(2))
                        .executes(ProfileCommand::show)
                        .then(Commands.literal("set")
                                .then(Commands.argument("key", StringArgumentType.word())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider
                                                .suggest(ProfileKeys.all().keySet(),
                                                        builder))
                                        .then(Commands.argument("value",
                                                        StringArgumentType.greedyString())
                                                .executes(ProfileCommand::set))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("key", StringArgumentType.word())
                                        .executes(ProfileCommand::clear)))));
    }

    private static JsonObject held(JsonObject core) {
        JsonObject held = Json.object(core, OBJECT);
        return held == null ? new JsonObject() : held;
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "profile", () -> {
            JsonObject held = held(SettingsStore.load(source.getServer(),
                    Layout.CORE_ID));
            Reply.data("profile", held);
            Chat.header(source, "Profile keys", held.size() + " set");
            for (Map.Entry<String, JsonElement> e : held.entrySet()) {
                Chat.profileKey(source, e.getKey(), e.getValue().toString());
            }
            if (held.size() == 0) {
                Chat.note(source, "None, so the pack's profile carries its world "
                        + "style and the mod's defaults for everything else.");
            }
            return 1;
        });
    }

    private static int set(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "profile set", () -> {
            String key = StringArgumentType.getString(ctx, "key");
            String text = StringArgumentType.getString(ctx, "value").trim();
            ProfileKeys.Key known = ProfileKeys.get(key);
            if (known == null) {
                Chat.fail(source, "That is not a profile key", key,
                        "/lcdev key <name> describes one. Names are exact, capitals "
                                + "included, as in cityChance");
                return 0;
            }
            JsonPrimitive value = typed(known.type(), text);
            if (value == null) {
                Chat.fail(source, "That value is not the type the key takes",
                        key + " " + text,
                        key + " takes " + wants(known.type()) + ". A profile with "
                                + "text where Lost Cities reads true or false stops "
                                + "the server as it starts");
                return 0;
            }
            return write(source, key, value);
        });
    }

    /**
     * A value as the type its key declares, or null where the text is not one.
     *
     * <p>Held to the type, not guessed from how the text looks. Lost Cities casts
     * what it reads: measured, {@code "false"} as text under a key it reads as a
     * boolean throws a ClassCastException while the mod is constructed, and the
     * server does not start. A value that looks nearly right is the dangerous one.
     */
    @javax.annotation.Nullable
    private static JsonPrimitive typed(@javax.annotation.Nullable String type,
                                       String text) {
        String kind = type == null ? "" : type.toLowerCase(java.util.Locale.ROOT);
        try {
            switch (kind) {
                case "boolean":
                    return text.equals("true") || text.equals("false")
                            ? new JsonPrimitive(Boolean.parseBoolean(text)) : null;
                case "int":
                    return new JsonPrimitive(Long.parseLong(text));
                case "float":
                case "double":
                    double number = Double.parseDouble(text);
                    return Double.isFinite(number) ? new JsonPrimitive(number) : null;
                default:
                    return new JsonPrimitive(text);
            }
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String wants(@javax.annotation.Nullable String type) {
        String kind = type == null ? "" : type.toLowerCase(java.util.Locale.ROOT);
        return switch (kind) {
            case "boolean" -> "true or false";
            case "int" -> "a whole number";
            case "float", "double" -> "a number";
            default -> "text";
        };
    }

    private static int clear(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        return CommandSupport.guarded(source, "profile clear",
                () -> write(source, StringArgumentType.getString(ctx, "key"), null));
    }

    /** Set a key, or with a null value remove it, and save the front desk. */
    private static int write(CommandSourceStack source, String key,
                             JsonPrimitive value) throws IOException {
        JsonObject core = SettingsStore.load(source.getServer(), Layout.CORE_ID);
        JsonObject held = held(core);
        if (value == null && !held.has(key)) {
            Chat.fail(source, "That key is not set", key, null);
            return 0;
        }
        if (value == null) {
            held.remove(key);
        } else {
            held.add(key, value);
        }
        if (held.size() == 0) {
            core.remove(OBJECT);
        } else {
            core.add(OBJECT, held);
        }
        SettingsStore.save(source.getServer(), Layout.CORE_ID, null, core);
        Reply.data("profile", held);
        Chat.header(source, "Profile", key);
        Chat.profileKey(source, key, value == null ? "cleared" : value.toString());
        return 1;
    }
}
