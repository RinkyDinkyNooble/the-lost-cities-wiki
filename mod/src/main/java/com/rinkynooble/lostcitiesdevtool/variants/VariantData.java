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
                           Map<String, VariantKeys.Scattered> scattered,
                           List<Finding> findings) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of());

        public boolean any() {
            return !buildings.isEmpty() || !multis.isEmpty() || !parts.isEmpty() || !styles.isEmpty()
                    || !scattered.isEmpty();
        }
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

    /** What a scattered file declares, {@link VariantKeys.Scattered#NONE} where it writes none of the keys. */
    public static VariantKeys.Scattered scattered(String id) {
        return current.scattered.getOrDefault(id, VariantKeys.Scattered.NONE);
    }

    /** Every kind read: the five that carry keys, and the three the cross-file checks need. */
    private static final List<String> KINDS = List.of("buildings", "multibuildings", "parts", "citystyles",
            "scattered", "styles", "palettes", "worldstyles");

    @Override
    protected Snapshot prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<String, VariantKeys.Asset> buildings = new HashMap<>();
        Map<String, VariantKeys.Asset> multis = new HashMap<>();
        Map<String, VariantKeys.Asset> parts = new HashMap<>();
        Map<String, VariantKeys.Style> raw = new HashMap<>();
        Map<String, VariantKeys.Scattered> scattered = new HashMap<>();
        List<Finding> findings = new ArrayList<>();
        Map<String, Map<String, JsonObject>> all = new HashMap<>();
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
            keys(all.get("scattered"), findings, "scattered", (id, o, p) -> {
                VariantKeys.Scattered u = VariantKeys.scattered(o, p);
                if (u != VariantKeys.Scattered.NONE) {
                    scattered.put(id, u);
                }
            });
            if (Config.validateOnLoad()) {
                CrossChecks.Assets assets = new CrossChecks.Assets(all);
                findings.addAll(CrossChecks.run(assets));
            }
        } catch (Exception e) {
            LostCitiesDevTool.LOGGER.error("DevTool could not read variant keys: {}", e.toString());
        }
        Map<String, VariantKeys.Style> styles = resolve(raw);
        return new Snapshot(Map.copyOf(buildings), Map.copyOf(multis), Map.copyOf(parts),
                Map.copyOf(styles), Map.copyOf(scattered), List.copyOf(findings));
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
                            + "{} parts, {} city styles and {} scattered units declare rotations, skins, "
                            + "connections or selection",
                    snapshot.buildings.size(), snapshot.multis.size(), snapshot.parts.size(),
                    snapshot.styles.size(), snapshot.scattered.size());
        }
    }
}
