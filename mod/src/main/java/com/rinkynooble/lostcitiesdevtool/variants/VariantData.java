package com.rinkynooble.lostcitiesdevtool.variants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.AssetText;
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
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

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

    /**
     * What one load found. Empty maps where nothing declares a key.
     *
     * @param laying the buildings that declare, themselves or in a part of theirs, a key
     *               that changes how they are laid
     * @param named  the multibuilding files whose own name reads like a turned copy's
     *               ({@code x.r90}), with no {@code x} it could be a copy of
     */
    public record Snapshot(Map<String, VariantKeys.Asset> buildings,
                           Map<String, VariantKeys.Asset> multis,
                           Map<String, VariantKeys.Asset> parts,
                           Map<String, VariantKeys.Style> styles,
                           Map<String, VariantKeys.Scattered> scattered,
                           Set<String> laying,
                           Set<String> named,
                           List<Finding> findings) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Set.of(),
                Set.of(), List.of());

        public boolean any() {
            return !buildings.isEmpty() || !multis.isEmpty() || !parts.isEmpty() || !styles.isEmpty()
                    || !scattered.isEmpty();
        }
    }

    private static volatile Snapshot current = Snapshot.EMPTY;

    public static Snapshot current() {
        return current;
    }

    // What each kind of file declares, its NONE where it writes none of the keys.

    public static VariantKeys.Asset building(String id) {
        return current.buildings.getOrDefault(id, VariantKeys.Asset.NONE);
    }

    public static VariantKeys.Asset multi(String id) {
        return current.multis.getOrDefault(id, VariantKeys.Asset.NONE);
    }

    public static VariantKeys.Asset part(String id) {
        return current.parts.getOrDefault(id, VariantKeys.Asset.NONE);
    }

    @Nullable
    public static VariantKeys.Style style(String id) {
        return current.styles.get(id);
    }

    public static VariantKeys.Scattered scattered(String id) {
        return current.scattered.getOrDefault(id, VariantKeys.Scattered.NONE);
    }

    /** Whether a building, or a part of it, declares a key that changes how it is laid. */
    public static boolean lays(String building) {
        return current.laying.contains(building);
    }

    /** Whether a multibuilding called {@code x.r90} is a file of that name and no turned copy. */
    static boolean named(String multi) {
        return current.named.contains(multi);
    }

    /** Every kind read: the five that carry keys, and the three the cross-file checks need. */
    private static final List<String> KINDS = List.of("buildings", "multibuildings", "parts", "citystyles",
            "scattered", "styles", "palettes", "worldstyles");

    @Override
    protected Snapshot prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<String, VariantKeys.Asset> buildings = Map.of();
        Map<String, VariantKeys.Asset> multis = Map.of();
        Map<String, VariantKeys.Asset> parts = Map.of();
        Map<String, VariantKeys.Style> styles = Map.of();
        Map<String, VariantKeys.Scattered> scattered = Map.of();
        Set<String> laying = new HashSet<>();
        Set<String> named = new HashSet<>();
        List<Finding> findings = new ArrayList<>();
        Map<String, Map<String, JsonObject>> all = new HashMap<>();
        try {
            for (String kind : KINDS) {
                all.put(kind, read(manager, kind, findings));
            }
            buildings = keys(all, "buildings", findings, VariantKeys::asset, VariantKeys.Asset.NONE);
            multis = keys(all, "multibuildings", findings, VariantKeys::asset, VariantKeys.Asset.NONE);
            parts = keys(all, "parts", findings, VariantKeys::asset, VariantKeys.Asset.NONE);
            styles = resolve(keys(all, "citystyles", findings, VariantKeys::style, VariantKeys.Style.NONE));
            scattered = keys(all, "scattered", findings, VariantKeys::scattered, VariantKeys.Scattered.NONE);
            for (Map.Entry<String, JsonObject> b : all.get("buildings").entrySet()) {
                boolean lays = buildings.getOrDefault(b.getKey(), VariantKeys.Asset.NONE).lays();
                for (String p : CrossChecks.partsOf(b.getValue())) {
                    lays |= parts.getOrDefault(p, VariantKeys.Asset.NONE).lays();
                }
                if (lays) {
                    laying.add(b.getKey());
                }
            }
            for (String id : all.get("multibuildings").keySet()) {
                String base = Variants.copyOf(id);
                if (base != null && !all.get("multibuildings").containsKey(base)) {
                    named.add(id);
                }
            }
            if (Config.validateOnLoad()) {
                CrossChecks.Assets assets = new CrossChecks.Assets(all);
                findings.addAll(CrossChecks.run(assets));
            }
        } catch (Exception e) {
            LostCitiesDevTool.LOGGER.error("DevTool could not read variant keys: {}", e.toString());
        }
        return new Snapshot(Map.copyOf(buildings), Map.copyOf(multis), Map.copyOf(parts),
                Map.copyOf(styles), Map.copyOf(scattered), Set.copyOf(laying),
                Set.copyOf(named), List.copyOf(findings));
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

    /** What every file of one kind declares, leaving out the ones that declare nothing. */
    private static <T> Map<String, T> keys(Map<String, Map<String, JsonObject>> all, String kind,
                                           List<Finding> findings, BiFunction<JsonObject, List<String>, T> reader,
                                           T none) {
        Map<String, T> out = new HashMap<>();
        for (Map.Entry<String, JsonObject> e : all.get(kind).entrySet()) {
            if (!mayDeclare(e.getValue())) {
                continue;
            }
            List<String> problems = new ArrayList<>();
            T declared = reader.apply(e.getValue(), problems);
            if (declared != none) {
                out.put(e.getKey(), declared);
            }
            String name = CrossChecks.file(kind, e.getKey());
            for (String p : problems) {
                findings.add(Finding.warn(name, 0, p, "This key is the DevTool's own; "
                        + "the asset generates as Lost Cities has it until it is fixed"));
            }
        }
        return out;
    }

    /** Every asset of a kind, by id, parsed in the relaxed form. A file that is not JSON is the asset check's to report. */
    private static Map<String, JsonObject> read(ResourceManager manager, String kind, List<Finding> findings) {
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
            try {
                text = AssetText.read(entry.getValue()::open);
            } catch (IOException e) {
                findings.add(Finding.error(file.getNamespace() + ":" + file.getPath(), 0,
                        "cannot be read, so none of the DevTool's keys in it apply: " + e.getMessage(),
                        "Run /reload, and check the file if this is still here"));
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
        current = snapshot;
        Variants.clearCaches();
        if (snapshot.any()) {
            LostCitiesDevTool.LOGGER.info("DevTool variants: {} buildings, {} multibuildings, "
                            + "{} parts, {} city styles and {} scattered units declare rotations, skins, "
                            + "connections or selection",
                    snapshot.buildings.size(), snapshot.multis.size(), snapshot.parts.size(),
                    snapshot.styles.size(), snapshot.scattered.size());
        }
    }
}
