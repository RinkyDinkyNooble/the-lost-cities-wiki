package com.rinkynooble.lostcitiesdevtool.variants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.CrossChecks;
import com.rinkynooble.lostcitiesdevtool.core.Finding;
import com.rinkynooble.lostcitiesdevtool.core.Json5Text;
import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.json5.Json5;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads the DevTool's own keys (rotations, skins, connections, groups, selection
 * modes and city skin rules) from Lost Cities' asset files when datapacks load.
 *
 * <p>Lost Cities parses the same files into its own objects and drops any key it
 * has no field for, so these are read from the raw JSON beside it. Ids are full
 * {@code namespace:path} strings, as {@code getId().toString()} gives them.
 *
 * <p>Lost Cities reads its assets once a world loads and not on {@code /reload};
 * this reads on both. After a {@code /reload} the keys here are the files on disk,
 * while Lost Cities still holds the ones it loaded, which matters only to an
 * author editing a pack under a running server.
 */
public final class VariantData extends SimplePreparableReloadListener<VariantData.Snapshot> {

    /** What one load found. Empty maps where nothing declares a key. */
    public record Snapshot(Map<String, VariantKeys.Asset> buildings,
                           Map<String, VariantKeys.Asset> multis,
                           Map<String, VariantKeys.Asset> parts,
                           Map<String, VariantKeys.Style> styles,
                           List<Finding> findings, List<Candidate> turned) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of());

        public boolean any() {
            return !buildings.isEmpty() || !multis.isEmpty() || !parts.isEmpty() || !styles.isEmpty();
        }
    }

    /** A block a turning building's palettes name, to be asked of the game once its tags are bound. */
    public record Candidate(String file, String chr, String block) {
    }

    private static volatile Snapshot current = Snapshot.EMPTY;

    public static Snapshot current() {
        return current;
    }

    /** For a check: replace what was loaded. */
    public static void set(Snapshot s) {
        current = s;
        Variants.clearCaches();
    }

    @Nullable
    public static VariantKeys.Asset building(String id) {
        return current.buildings.get(id);
    }

    @Nullable
    public static VariantKeys.Asset multi(String id) {
        return current.multis.get(id);
    }

    @Nullable
    public static VariantKeys.Asset part(String id) {
        return current.parts.get(id);
    }

    @Nullable
    public static VariantKeys.Style style(String id) {
        return current.styles.get(id);
    }

    /** Every kind read: the four that carry keys, and the three the cross-file checks need. */
    private static final List<String> KINDS = List.of("buildings", "multibuildings", "parts", "citystyles",
            "styles", "palettes", "worldstyles");

    @Override
    protected Snapshot prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<String, VariantKeys.Asset> buildings = new HashMap<>();
        Map<String, VariantKeys.Asset> multis = new HashMap<>();
        Map<String, VariantKeys.Asset> parts = new HashMap<>();
        Map<String, VariantKeys.Style> raw = new HashMap<>();
        List<Finding> findings = new ArrayList<>();
        Map<String, Map<String, JsonObject>> all = new HashMap<>();
        List<Candidate> turned = new ArrayList<>();
        try {
            for (String kind : KINDS) {
                all.put(kind, read(manager, kind));
            }
            keys(all.get("buildings"), findings, "buildings", (id, o, p) -> put(buildings, id, VariantKeys.asset(o, p)));
            keys(all.get("multibuildings"), findings, "multibuildings", (id, o, p) -> put(multis, id, VariantKeys.asset(o, p)));
            keys(all.get("parts"), findings, "parts", (id, o, p) -> put(parts, id, VariantKeys.asset(o, p)));
            keys(all.get("citystyles"), findings, "citystyles", (id, o, p) -> {
                VariantKeys.Style s = VariantKeys.style(o, p);
                if (s != VariantKeys.Style.NONE) {
                    raw.put(id, s);
                }
            });
            if (Config.validateOnLoad()) {
                CrossChecks.Assets assets = new CrossChecks.Assets(all);
                findings.addAll(CrossChecks.run(assets));
                candidates(assets, all, turned);
            }
        } catch (Exception e) {
            LostCitiesDevTool.LOGGER.error("DevTool could not read variant keys: {}", e.toString());
        }
        Map<String, VariantKeys.Style> styles = resolve(raw);
        return new Snapshot(Map.copyOf(buildings), Map.copyOf(multis), Map.copyOf(parts),
                Map.copyOf(styles), List.copyOf(findings), List.copyOf(turned));
    }

    /** Every block string the palettes of a turning building and its parts name. */
    private static void candidates(CrossChecks.Assets assets, Map<String, Map<String, JsonObject>> all,
                                   List<Candidate> out) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String b : CrossChecks.turning(assets)) {
            JsonObject building = all.get("buildings").get(b);
            if (building == null) {
                continue;
            }
            palette(all, "buildings", b, building, out, seen);
            for (String p : CrossChecks.partsOf(building)) {
                JsonObject part = all.get("parts").get(p);
                if (part != null) {
                    palette(all, "parts", p, part, out, seen);
                }
            }
        }
    }

    private static void palette(Map<String, Map<String, JsonObject>> all, String kind, String id, JsonObject asset,
                                List<Candidate> out, java.util.Set<String> seen) {
        List<JsonObject> palettes = new ArrayList<>();
        if (asset.has("palette") && asset.get("palette").isJsonObject()) {
            palettes.add(asset.getAsJsonObject("palette"));
        }
        if (asset.has("refpalette") && asset.get("refpalette").isJsonPrimitive()) {
            JsonObject ref = all.get("palettes").get(Variants.qualify(asset.get("refpalette").getAsString()));
            if (ref != null) {
                palettes.add(ref);
            }
        }
        String file = CrossChecks.file(kind, id);
        for (JsonObject pal : palettes) {
            if (!pal.has("palette") || !pal.get("palette").isJsonArray()) {
                continue;
            }
            for (var e : pal.getAsJsonArray("palette")) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject entry = e.getAsJsonObject();
                String chr = entry.has("char") ? entry.get("char").getAsString() : "?";
                List<String> blocks = new ArrayList<>();
                if (entry.has("block") && entry.get("block").isJsonPrimitive()) {
                    blocks.add(entry.get("block").getAsString());
                }
                if (entry.has("blocks") && entry.get("blocks").isJsonArray()) {
                    for (var be : entry.getAsJsonArray("blocks")) {
                        if (be.isJsonObject() && be.getAsJsonObject().has("block")) {
                            blocks.add(be.getAsJsonObject().get("block").getAsString());
                        }
                    }
                }
                for (String block : blocks) {
                    if (seen.add(block)) {
                        out.add(new Candidate(file, chr, block));
                    }
                }
            }
        }
    }

    /**
     * The turning buildings' blocks that name a horizontal way the game does not
     * turn. Asked once the server has started, because the DevTool's own tags
     * ({@code keep_facing}, {@code turn_facing}) are bound only after every reload
     * listener has run.
     */
    public static List<Finding> turnSuspects() {
        List<Finding> out = new ArrayList<>();
        for (Candidate c : current.turned) {
            net.minecraft.world.level.block.state.BlockState s = States.state(c.block());
            if (s != null && States.turnsWrong(s)) {
                out.add(Finding.warn(c.file(), 0, "char '" + c.chr() + "': " + c.block()
                                + " names a way to face, and the game's rotate() leaves it as it is; a turned copy keeps "
                                + "it facing as written",
                        "Tag it lostcities_devtool:turn_facing to turn its `facing` by name, or "
                                + "lostcities_devtool:keep_facing to say it is meant to stay"));
            }
        }
        return out;
    }

    private static void put(Map<String, VariantKeys.Asset> map, String id, VariantKeys.Asset a) {
        if (a != VariantKeys.Asset.NONE) {
            map.put(id, a);
        }
    }

    /**
     * Fill each style's unset keys from the style it inherits, as Lost Cities does
     * for its own keys. A style that sets {@code skinrules} replaces the inherited
     * list rather than adding to it, so a child can drop a parent's rule.
     */
    static Map<String, VariantKeys.Style> resolve(Map<String, VariantKeys.Style> raw) {
        Map<String, VariantKeys.Style> out = new HashMap<>();
        for (String id : raw.keySet()) {
            String selection = null;
            String multi = null;
            List<VariantKeys.Rule> rules = null;
            Set<String> seen = new HashSet<>();
            String at = id;
            while (at != null && seen.add(at)) {
                VariantKeys.Style s = raw.get(at);
                if (s == null) {
                    break;
                }
                if (selection == null) {
                    selection = s.selection();
                }
                if (multi == null) {
                    multi = s.multiselection();
                }
                if (rules == null) {
                    rules = s.rules();
                }
                at = s.inherit() == null ? null : Variants.qualify(s.inherit());
            }
            if (selection != null || multi != null || rules != null) {
                out.put(id, new VariantKeys.Style(selection, multi, rules, null));
            }
        }
        return out;
    }

    private interface Reader {
        void read(String id, JsonObject json, List<String> problems);
    }

    private static void keys(Map<String, JsonObject> files, List<Finding> findings, String kind, Reader reader) {
        for (Map.Entry<String, JsonObject> e : files.entrySet()) {
            if (!mayDeclare(e.getValue())) {
                continue;
            }
            List<String> problems = new ArrayList<>();
            reader.read(e.getKey(), e.getValue(), problems);
            String name = CrossChecks.file(kind, e.getKey());
            for (String p : problems) {
                findings.add(Finding.warn(name, 0, p, "This key is the DevTool's own; "
                        + "the asset generates as Lost Cities has it until it is fixed"));
            }
        }
    }

    /** Every asset of a kind, by id, parsed in the relaxed form. A file that is not JSON is the asset check's to report. */
    private static Map<String, JsonObject> read(ResourceManager manager, String kind) {
        String folder = "lostcities/" + kind;
        Map<ResourceLocation, Resource> json = manager.listResources(folder,
                loc -> loc.getPath().endsWith(Json5Text.EXT_JSON));
        Map<ResourceLocation, Resource> chosen = Config.acceptJson5Extension()
                ? Json5.merge(manager, folder, json).files() : json;
        Map<String, JsonObject> out = new HashMap<>();
        for (Map.Entry<ResourceLocation, Resource> entry : chosen.entrySet()) {
            ResourceLocation file = entry.getKey();
            String path = file.getPath().substring(folder.length() + 1);
            int dot = path.lastIndexOf('.');
            if (dot > 0) {
                path = path.substring(0, dot);
            }
            String text;
            try (BufferedReader r = entry.getValue().openAsReader()) {
                text = r.lines().collect(Collectors.joining("\n"));
            } catch (Exception e) {
                continue;
            }
            try {
                out.put(file.getNamespace() + ":" + path,
                        JsonParser.parseString(Json5Text.sanitise(text)).getAsJsonObject());
            } catch (Exception e) {
                // Reported by the asset check.
            }
        }
        return out;
    }

    /** Whether an asset names any of the keys, or inherits a style that may. */
    private static boolean mayDeclare(JsonObject o) {
        for (String k : VariantKeys.ALL) {
            if (o.has(k)) {
                return true;
            }
        }
        return o.has("inherit");
    }

    @Override
    protected void apply(Snapshot snapshot, ResourceManager manager, ProfilerFiller profiler) {
        set(snapshot);
        if (snapshot.any()) {
            LostCitiesDevTool.LOGGER.info("DevTool variants: {} buildings, {} multibuildings, "
                            + "{} parts and {} city styles declare rotations, skins, connections or selection",
                    snapshot.buildings.size(), snapshot.multis.size(), snapshot.parts.size(),
                    snapshot.styles.size());
        }
    }
}
