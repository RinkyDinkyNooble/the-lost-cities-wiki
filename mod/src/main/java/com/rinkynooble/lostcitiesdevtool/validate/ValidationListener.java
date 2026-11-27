package com.rinkynooble.lostcitiesdevtool.validate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.AssetValidator;
import com.rinkynooble.lostcitiesdevtool.core.Finding;
import com.rinkynooble.lostcitiesdevtool.core.Json5Text;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.json5.Json5;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.io.BufferedReader;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;

/**
 * Reads every Lost Cities asset file when datapacks load, and reports what will fail
 * before a chunk is generated.
 *
 * <p>The mod discovers these faults during generation, one chunk at a time, often
 * thousands of times over and with the wrong coordinates attached. Everything checked
 * here is decidable from a single file, so it can be said once, at load, with a file
 * name and a line number.
 */
public class ValidationListener extends SimplePreparableReloadListener<List<Finding>> {

    /**
     * The asset folders worth reading. Others carry no rule this can check.
     *
     * <p>{@code conditions} and {@code worldstyles} were missing, so the Condition
     * rules and the monorail rule ran only in the JVM probe and on exports while
     * the README and the CurseForge page said they ran at load.
     */
    private static final List<String> KINDS =
            List.of("buildings", "palettes", "parts", "conditions", "worldstyles");

    /**
     * What one run of the check found.
     *
     * @param checked false where {@code validateOnLoad} is off and nothing was read
     * @param files   how many asset files were read
     */
    public record Last(boolean checked, int files, List<Finding> findings) {
    }

    private static volatile Last last;

    /** The most recent run, or null before the first. */
    @Nullable
    public static Last last() {
        return last;
    }

    /** Set while preparing, off the server thread, and read once when applying. */
    /**
     * Findings that need the server running (the DevTool's tags bound), added to
     * the last load's. Called once a server has started.
     */
    public static void addLate(List<Finding> late) {
        Last have = last;
        if (have == null || late.isEmpty()) {
            return;
        }
        List<Finding> merged = new ArrayList<>(have.findings());
        merged.addAll(late);
        last = new Last(have.checked(), have.files(), List.copyOf(merged));
        for (Finding f : late) {
            LostCitiesDevTool.LOGGER.warn("Lost Cities asset check: {}  {}  {}  ({})",
                    f.severity(), f.location(), f.message(), f.fix());
        }
    }

    private volatile boolean checked;
    private volatile int files;

    @Override
    protected List<Finding> prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<Finding> findings = new ArrayList<>();
        checked = Config.validateOnLoad();
        files = 0;
        if (!checked) {
            return findings;
        }
        int read = 0;

        boolean json5 = Config.acceptJson5Extension();
        for (String kind : KINDS) {
            String folder = "lostcities/" + kind;
            // Keyed by the name on disk rather than the name the loader sees, so a
            // finding names the file the author has to open, and chosen by the rule
            // the loader applies, so a shadowed file is not reported for faults
            // nothing will ever hit.
            Map<ResourceLocation, Resource> json = manager.listResources(folder,
                    loc -> loc.getPath().endsWith(Json5Text.EXT_JSON));
            Map<ResourceLocation, Resource> chosen = json5
                    ? Json5.merge(manager, folder, json).files() : json;
            for (Map.Entry<ResourceLocation, Resource> entry : chosen.entrySet()) {
                readOne(findings, kind, entry.getKey(), entry.getValue());
            }
            read += chosen.size();
        }
        files = read;
        return findings;
    }

    private void readOne(List<Finding> findings, String kind, ResourceLocation id,
                         Resource resource) {
        String file = id.getNamespace() + ":" + id.getPath();
        String raw;
        try (BufferedReader reader = resource.openAsReader()) {
            // Joined, not reduced. `reduce` with `+` allocates a fresh String for
            // every line and copies everything accumulated before it, which is
            // quadratic in the size of the file. Measured on a 132 KB, 5268 line
            // palette: 56ms against 1ms, for the same string. This runs once per
            // Lost Cities asset on every datapack load and every reload.
            raw = reader.lines().collect(Collectors.joining("\n"));
        } catch (Exception e) {
            findings.add(Finding.error(file, 0, "cannot be read: " + e.getMessage(),
                    "Check the file exists and is readable"));
            return;
        }
        JsonObject json;
        try {
            // Parse the relaxed form, since that is what the loader will see. Blanking
            // preserves offsets, so a line number found here still matches the file on
            // disk, comments and all.
            boolean relax = id.getPath().endsWith(Json5Text.EXT_JSON5)
                    || Config.acceptCommentsAndTrailingCommas();
            String forParsing = relax ? Json5Text.sanitise(raw) : raw;
            json = JsonParser.parseString(forParsing).getAsJsonObject();
        } catch (Exception e) {
            // The registry loader reports this too, but without saying which rule of
            // JSON was broken in a way an author can act on.
            findings.add(Finding.error(file, 0, "not valid JSON: " + e.getMessage(),
                    "A trailing comma and a comment are both rejected by strict JSON"));
            return;
        }
        try {
            findings.addAll(AssetValidator.validate(file, kind, json, raw));
        } catch (Exception e) {
            LostCitiesDevTool.LOGGER.error("DevTool could not check {}: {}", file, e.toString());
        }
    }

    @Override
    protected void apply(List<Finding> own, ResourceManager manager,
                         ProfilerFiller profiler) {
        // The variant keys were read by their own listener, which applies first.
        List<Finding> findings = new ArrayList<>(own);
        if (checked) {
            findings.addAll(com.rinkynooble.lostcitiesdevtool.variants.VariantData.current().findings());
        }
        last = new Last(checked, files, List.copyOf(findings));
        if (findings.isEmpty()) {
            if (Config.validateOnLoad()) {
                LostCitiesDevTool.LOGGER.info(
                        "Lost Cities assets checked, nothing to report");
            }
            return;
        }

        long errors = findings.stream()
                .filter(f -> f.severity() == Finding.Severity.ERROR).count();
        long warnings = findings.size() - errors;

        // Grouped by file, because an author fixes one file at a time.
        Map<String, List<Finding>> byFile = new LinkedHashMap<>();
        for (Finding f : findings) {
            byFile.computeIfAbsent(f.file(), k -> new ArrayList<>()).add(f);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Lost Cities asset check: ")
          .append(errors).append(errors == 1 ? " error, " : " errors, ")
          .append(warnings).append(warnings == 1 ? " warning" : " warnings");
        for (Map.Entry<String, List<Finding>> e : byFile.entrySet()) {
            for (Finding f : e.getValue()) {
                sb.append("\n  ").append(f.severity()).append("  ")
                  .append(f.location()).append("  ").append(f.message())
                  .append("\n         ").append(f.fix());
            }
        }
        sb.append("\n  Every one of these fails during chunk generation instead, "
                + "once per affected chunk.");

        if (errors > 0) {
            LostCitiesDevTool.LOGGER.error(sb.toString());
        } else {
            LostCitiesDevTool.LOGGER.warn(sb.toString());
        }
    }
}
