package com.rinkynooble.lostcitiesdevtool.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One command's answer, as a program reads it.
 *
 * <p>Chat is written for a person: a value longer than the chat box is cut and the
 * whole of it goes behind a hover, a coordinate is a link, a path copies itself. A
 * console and an RCON client get the cut text and none of the rest, so a program
 * driving the server was reading sentences and guessing.
 *
 * <p>While a reply is being collected every line a command writes is still recorded
 * as text, and the parts of it that are facts are recorded again as what they are: a
 * key with its whole value, a position as numbers, a failure as its three parts, a
 * finding with its file and line. A command that knows more than its lines say adds
 * that under {@code data}.
 *
 * <p>Nothing here changes what a person sees. With no reply being collected every
 * recorder returns at once.
 *
 * <p><b>One per thread.</b> A command runs to its end on the server thread, so the
 * reply being collected is whichever one that thread started.
 */
public final class Reply {

    private static final ThreadLocal<Reply> CURRENT = new ThreadLocal<>();

    /** How many characters of reply the server puts in one RCON packet. */
    private static final int RCON_PACKET = 4096;

    /** About how much of a refusal's text is repeated as its reason. */
    private static final int REASON_LENGTH = 600;

    /** A namespaced asset, as against a plot's name or a path on a drive. */
    private static final java.util.regex.Pattern ASSET =
            java.util.regex.Pattern.compile("[a-z0-9_.-]{2,}:[a-z0-9_./-]+");

    private final JsonObject data = new JsonObject();
    private final JsonArray findings = new JsonArray();
    private final JsonArray failures = new JsonArray();
    private final JsonArray warnings = new JsonArray();
    private final JsonArray facts = new JsonArray();
    private final JsonArray text = new JsonArray();

    private Reply() {
    }

    /** Start collecting on this thread, or null where a reply is already open. */
    @Nullable
    public static Reply begin() {
        if (CURRENT.get() != null) {
            return null;
        }
        Reply reply = new Reply();
        CURRENT.set(reply);
        return reply;
    }

    public static void end() {
        CURRENT.remove();
    }

    /** Whether anything is listening, for a caller whose data costs something to build. */
    public static boolean capturing() {
        return CURRENT.get() != null;
    }

    // ------------------------------------------------------------------ recorders

    /** A line as the console shows it. */
    public static void text(String line) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.text.add(line);
        }
    }

    /** A key and its whole value, however long. */
    public static void fact(String key, @Nullable String value) {
        Reply r = CURRENT.get();
        if (r != null) {
            JsonObject o = new JsonObject();
            o.addProperty("key", key.strip());
            o.addProperty("value", value);
            r.facts.add(o);
        }
    }

    public static void position(String key, String dimension, int x, int y, int z) {
        Reply r = CURRENT.get();
        if (r != null) {
            JsonObject o = new JsonObject();
            o.addProperty("key", key.strip());
            o.addProperty("dimension", dimension);
            o.addProperty("x", x);
            o.addProperty("y", y);
            o.addProperty("z", z);
            r.facts.add(o);
        }
    }

    public static void path(String key, String path) {
        Reply r = CURRENT.get();
        if (r != null) {
            JsonObject o = new JsonObject();
            o.addProperty("key", key.strip());
            o.addProperty("path", path);
            r.facts.add(o);
        }
    }

    public static void failure(String subject, @Nullable String where,
                               @Nullable String fix) {
        Reply r = CURRENT.get();
        if (r != null) {
            JsonObject o = new JsonObject();
            o.addProperty("subject", subject);
            o.addProperty("where", where);
            o.addProperty("fix", fix);
            r.failures.add(o);
        }
    }

    public static void warning(String text) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.warnings.add(text);
        }
    }

    public static void findings(List<Finding> list) {
        Reply r = CURRENT.get();
        if (r == null) {
            return;
        }
        for (Finding f : list) {
            JsonObject o = new JsonObject();
            o.addProperty("severity", f.severity() == Finding.Severity.ERROR
                    ? "error" : "warn");
            o.addProperty("file", f.file());
            // Whose file it is, where the file is an asset and not a plot: a
            // caller with its own pack wants its own findings, and Lost Cities'
            // own files have some.
            if (f.file() != null && ASSET.matcher(f.file()).matches()) {
                o.addProperty("namespace", f.file().substring(0, f.file().indexOf(':')));
            }
            o.addProperty("line", f.line());
            o.addProperty("message", f.message());
            o.addProperty("fix", f.fix());
            r.findings.add(o);
        }
    }

    /** Something the command knows that its lines do not say in a usable shape. */
    public static void data(String key, JsonElement value) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.data.add(key, value);
        }
    }

    public static void data(String key, String value) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.data.addProperty(key, value);
        }
    }

    public static void data(String key, Number value) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.data.addProperty(key, value);
        }
    }

    public static void data(String key, boolean value) {
        Reply r = CURRENT.get();
        if (r != null) {
            r.data.addProperty(key, value);
        }
    }

    // --------------------------------------------------------------------- output

    /**
     * The reply on one line.
     *
     * <p>{@code ok} is the command's own result and no failure recorded. Both,
     * because a command can report a failure and still return a count, and a vanilla
     * command fails by result alone.
     *
     * <p><b>ASCII only.</b> Every character outside it is written as a unicode
     * escape, which is the same JSON. The server cuts a long reply into packets by
     * character count and a client that reassembles bytes can otherwise meet half a
     * character.
     *
     * <p><b>Never an exact number of packets long.</b> A client cannot tell a reply
     * that ends on a packet boundary from one with more to come, and waits. Trailing
     * spaces move it off the boundary and change nothing a parser reads.
     *
     * <p>Two lengths land there, not one. Forge ends every line it sends over RCON
     * with a newline and a vanilla server does not, so a line one character short of
     * the boundary is on it by the time Forge has sent it.
     */
    public String line(String command, int result) {
        if (result <= 0 && failures.isEmpty()) {
            // Refused by the game and not by this mod: a command that did not
            // parse, a number past an argument's limit, a vanilla command that
            // did nothing. Its reason is only ever a line of text, and a caller
            // told to read `failures` found `ok` false and no reason at all.
            StringBuilder said = new StringBuilder();
            for (JsonElement line : text) {
                if (said.length() < REASON_LENGTH) {
                    said.append(said.length() == 0 ? "" : " ").append(line.getAsString());
                }
            }
            // Written straight in: by now collecting has ended, and the recorder
            // above would have nowhere to put it.
            JsonObject refused = new JsonObject();
            refused.addProperty("subject", said.length() == 0
                    ? "The command did nothing and said nothing" : said.toString());
            refused.addProperty("where", (String) null);
            refused.addProperty("fix", (String) null);
            failures.add(refused);
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", result > 0 && failures.isEmpty());
        o.addProperty("command", command);
        o.addProperty("result", result);
        o.add("data", data);
        o.add("findings", findings);
        o.add("failures", failures);
        o.add("warnings", warnings);
        o.add("facts", facts);
        o.add("text", text);
        StringBuilder line = new StringBuilder(ascii(Json.COMPACT.toJson(o)));
        while (line.length() % RCON_PACKET == 0
                || (line.length() + 1) % RCON_PACKET == 0) {
            line.append(' ');
        }
        return line.toString();
    }

    private static String ascii(String json) {
        StringBuilder out = new StringBuilder(json.length() + 16);
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
