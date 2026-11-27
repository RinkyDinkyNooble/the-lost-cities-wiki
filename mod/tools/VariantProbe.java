import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.CrossChecks;
import com.rinkynooble.lostcitiesdevtool.core.Finding;
import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

/**
 * The variant keys' own rules, in a plain JVM. Run it with check-variant-keys.py.
 *
 * Covers what needs no game: reading the keys (and refusing a bad value without
 * throwing), the rolls, turning a grid and its inverse, and turning what a command
 * says about positions and headings. Turning block states needs the game's block
 * registry and is checked on a server by check-variants.py.
 */
public class VariantProbe {

    static int failures = 0;

    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (ok ? "" : "  " + detail));
        if (!ok) {
            failures++;
        }
    }

    static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    public static void main(String[] args) {
        // 1. Absent keys: nothing declared, Lost Cities' behaviour.
        List<String> p = new ArrayList<>();
        VariantKeys.Asset none = VariantKeys.asset(json("{\"parts\":[]}"), p);
        check("1 absent keys declare nothing", none == VariantKeys.Asset.NONE && p.isEmpty(), p.toString());

        // 2. A list of degrees, an object of weights.
        p.clear();
        VariantKeys.Asset a = VariantKeys.asset(json("{\"rotations\":[0,90,180,270]}"), p);
        check("2a list of degrees turns", a.rotations().turns() && p.isEmpty(), p.toString());
        VariantKeys.Asset w = VariantKeys.asset(json("{\"rotations\":{\"0\":3,\"90\":1}}"), p);
        int[] hits = new int[4];
        for (int i = 0; i < 40000; i++) {
            hits[w.rotations().pick(VariantKeys.unit(VariantKeys.mix(7, 1, i, 2)))]++;
        }
        System.out.println("       weights 3:1 gave " + hits[0] + " / " + hits[1] + " / " + hits[2] + " / " + hits[3]);
        check("2b weights 3:1 land near 3:1", hits[2] == 0 && hits[3] == 0
                && Math.abs(hits[0] / (double) hits[1] - 3.0) < 0.2, "");

        // 3. Bad values are reported and ignored, never thrown.
        p.clear();
        VariantKeys.Asset bad = VariantKeys.asset(json("{\"rotations\":[45],\"connections\":\"weld\","
                + "\"skins\":[{\"factor\":1},{\"name\":\"x\",\"map\":3}],\"skinrules\":\"no\",\"group\":5}"), p);
        System.out.println("       problems: " + p);
        check("3a every bad value named", p.size() >= 6, p.toString());
        check("3b and treated as absent", !bad.rotations().turns() && bad.connections() == null
                && bad.group() == null, "");
        p.clear();
        VariantKeys.asset(json("{\"rotations\":\"all\"}"), p);
        VariantKeys.style(json("{\"selection\":\"spread\",\"skinrules\":[{\"to\":\"x\"}]}"), p);
        check("3c wrong shapes reported", p.size() == 3, p.toString());

        // 4. Skins and their fields.
        p.clear();
        VariantKeys.Asset s = VariantKeys.asset(json("{\"skins\":[{\"name\":\"base\",\"factor\":3},"
                + "{\"name\":\"dark\",\"palette\":\"abza:dark\",\"map\":{\"minecraft:white_wool\":\"minecraft:black_wool\"},"
                + "\"keep\":[\"S\",\"minecraft:oak_sign\"],\"commands\":true,\"final\":true}],\"skinmode\":\"own\"}"), p);
        VariantKeys.Skin dark = s.skin("dark");
        check("4a skins read", p.isEmpty() && s.skins().size() == 2 && dark != null && s.ownSkin()
                && dark.commands() && dark.fin() && dark.keep().contains("S") && !dark.isBase()
                && s.skin("base").isBase(), p.toString());
        int base = 0;
        for (int i = 0; i < 40000; i++) {
            if (VariantKeys.pickSkin(s.skins(), VariantKeys.unit(VariantKeys.mix(9, i))).name().equals("base")) {
                base++;
            }
        }
        check("4b skin factors 3:1", Math.abs(base / 40000.0 - 0.75) < 0.01, "" + base);

        // 5. City style keys and rules.
        p.clear();
        VariantKeys.Style st = VariantKeys.style(json("{\"selection\":\"norepeat\",\"multiselection\":\"deck\","
                + "\"inherit\":\"citystyle_common\",\"skinrules\":[{\"match\":[\"#minecraft:wool\"],\"chars\":[\"a\"],"
                + "\"to\":[{\"block\":\"minecraft:red_wool\",\"factor\":2},\"minecraft:blue_wool\"],"
                + "\"when\":{\"minfloor\":1,\"maxfloor\":3,\"buildings\":[\"x:y\"],\"biomes\":{\"if_any\":[\"#minecraft:is_forest\"]}}}]}"), p);
        VariantKeys.Rule r = st.rules().get(0);
        check("5 style read", p.isEmpty() && "norepeat".equals(st.selection()) && "deck".equals(st.multiselection())
                && r.to().size() == 2 && r.minFloor() == 1 && r.maxFloor() == 3 && r.chars().contains('a')
                && r.biomes() != null && r.buildings().contains("x:y"), p.toString());

        // 6. Rolls depend only on their inputs.
        check("6 mix is stable and spreads", VariantKeys.mix(1, 2, 3) == VariantKeys.mix(1, 2, 3)
                && VariantKeys.mix(1, 2, 3) != VariantKeys.mix(1, 3, 2)
                && VariantKeys.mix(1, 2, 3) != VariantKeys.mix(2, 2, 3), "");

        // 7. Grids: Lost Cities' ROTATE_90 at chunk size, and the inverse.
        int[] c = VariantKeys.turnCell(1, 0, 0, 16, 16);
        int[] c2 = VariantKeys.turnCell(1, 3, 5, 16, 16);
        check("7a a quarter turn is (15 - z, x)", c[0] == 15 && c[1] == 0 && c2[0] == 10 && c2[1] == 3,
                c[0] + "," + c[1] + " " + c2[0] + "," + c2[1]);
        boolean bijective = true;
        for (int q = 0; q < 4; q++) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int x = 0; x < 3; x++) {
                for (int z = 0; z < 2; z++) {
                    int[] t = VariantKeys.turnCell(q, x, z, 3, 2);
                    int tx = VariantKeys.turnedDimX(q, 3, 2);
                    int tz = VariantKeys.turnedDimX(q, 2, 3);
                    bijective &= t[0] >= 0 && t[0] < tx && t[1] >= 0 && t[1] < tz && seen.add(t[0] + "," + t[1]);
                }
            }
        }
        check("7b every turn lands each cell of a 3 by 2 grid on its own cell of the turned grid", bijective, "");
        List<List<String>> grid = List.of(List.of("a"), List.of("b"));   // dimx 2, dimz 1: a west of b
        List<List<String>> g90 = VariantKeys.turnGrid(1, grid, 2, 1);
        List<List<String>> g180 = VariantKeys.turnGrid(2, grid, 2, 1);
        check("7c a 2x1 grid turned 90 is 1x2, a north of b", g90.size() == 1 && g90.get(0).equals(List.of("a", "b")),
                g90.toString());
        check("7d turned 180, b west of a", g180.size() == 2 && g180.get(0).get(0).equals("b"), g180.toString());

        // 8. Commands: positions and headings.
        String cmd = "setblock ~1 ~ ~ minecraft:stone";
        check("8a ~1 ~ ~ turned 90 is ~ ~ ~1", VariantKeys.turnCommandGeometry(cmd, 1).equals("setblock ~ ~ ~1 minecraft:stone"),
                VariantKeys.turnCommandGeometry(cmd, 1));
        check("8b turned 180 is ~-1 ~ ~", VariantKeys.turnCommandGeometry(cmd, 2).equals("setblock ~-1 ~ ~ minecraft:stone"),
                VariantKeys.turnCommandGeometry(cmd, 2));
        check("8c ~ ~ ~ is unchanged", VariantKeys.turnCommandGeometry("setblock ~ ~ ~ x:y", 3).equals("setblock ~ ~ ~ x:y"), "");
        check("8d four turns come back", VariantKeys.turnCommandGeometry(VariantKeys.turnCommandGeometry(
                "fill ~2 ~1 ~-3 ~4 ~2 ~0.5 x", 2), 2).equals("fill ~2 ~1 ~-3 ~4 ~2 ~0.5 x"), "");
        check("8e a yaw turns 90 a quarter", VariantKeys.turnCommandGeometry("summon x ~ ~ ~ {Rotation:[0f,0f]}", 1)
                .equals("summon x ~ ~ ~ {Rotation:[90f,0f]}"), VariantKeys.turnCommandGeometry("summon x ~ ~ ~ {Rotation:[0f,0f]}", 1));
        check("8f yaw: wraps into -180..180", VariantKeys.turnCommandGeometry("/spawnNPC yaw:180", 1).equals("/spawnNPC yaw:-90"),
                VariantKeys.turnCommandGeometry("/spawnNPC yaw:180", 1));
        check("8g ^ ^ ^ is left alone", VariantKeys.turnCommandGeometry("tp @s ^1 ^ ^2", 1).equals("tp @s ^1 ^ ^2"), "");
        check("8h side names turn", VariantKeys.turnSideName("north", 1).equals("east")
                && VariantKeys.turnSideName("west", 1).equals("north") && VariantKeys.turnSideName("up", 1).equals("up"), "");


        // 9. Cross-file gates.
        Map<String, Map<String, JsonObject>> all = new HashMap<>();
        for (String k : new String[]{"buildings", "multibuildings", "citystyles", "styles", "palettes", "worldstyles"}) {
            all.put(k, new HashMap<>());
        }
        all.get("worldstyles").put("t:w", json("{\"citystyles\":[{\"citystyle\":\"t:cs\"}],\"multisettings\":{\"areasize\":3}}"));
        all.get("citystyles").put("t:cs", json("{\"style\":\"t:st\",\"selectors\":{\"multibuildings\":"
                + "[{\"value\":\"t:wide\"},{\"value\":\"t:turns\"},{\"value\":\"t:fits\"}],\"buildings\":[{\"value\":\"t:own\"}]}}"));
        all.get("multibuildings").put("t:wide", json("{\"dimx\":4,\"dimz\":1,\"buildings\":[[\"t:a\"],[\"t:b\"],[\"t:b\"],[\"t:b\"]]}"));
        all.get("multibuildings").put("t:turns", json("{\"dimx\":3,\"dimz\":4,\"rotations\":[90],\"buildings\":[[\"t:a\"]]}"));
        all.get("multibuildings").put("t:fits", json("{\"dimx\":2,\"dimz\":1,\"buildings\":[[\"t:a\"],[\"t:ok\"]]}"));
        all.get("buildings").put("t:a", json("{\"minfloors\":2,\"maxfloors\":2,\"overrideFloors\":true,\"parts\":[{\"part\":\"x\"}]}"));
        all.get("buildings").put("t:b", json("{\"parts\":[{\"part\":\"x\",\"floor\":0},{\"part\":\"y\",\"top\":true}]}"));
        all.get("buildings").put("t:ok", json("{\"parts\":[{\"part\":\"x\",\"ground\":true},{\"part\":\"y\",\"ground\":false}]}"));
        all.get("buildings").put("t:own", json("{\"palette\":{\"palette\":[{\"char\":\"#\"},{\"char\":\"z\"}]},\"parts\":[]}"));
        all.get("styles").put("t:st", json("{\"randompalettes\":[[{\"factor\":1,\"palette\":\"t:p\"}]]}"));
        all.get("palettes").put("t:p", json("{\"palette\":[{\"char\":\"#\"},{\"char\":\"q\"}]}"));
        List<Finding> found = CrossChecks.run(new CrossChecks.Assets(all));
        for (Finding f : found) {
            System.out.println("       " + f.severity() + " " + f.file() + ": " + f.message());
        }
        check("9a a multibuilding past areasize", found.stream().anyMatch(f -> f.file().contains("wide") && f.message().contains("areasize")), "");
        check("9b turned past areasize", found.stream().anyMatch(f -> f.file().contains("turns") && f.message().contains("turned")), "");
        check("9c a chunk with no part for the first chunk's floors", found.stream().anyMatch(f -> f.file().contains("wide")
                && f.message().contains("t:b") && f.message().contains("level 1")), "");
        check("9d a grid whose chunks cover every level is quiet", found.stream().noneMatch(f -> f.file().contains("fits")), "");
        check("9e a building palette redefining a style character", found.stream().anyMatch(f -> f.file().contains("own")
                && f.message().contains("'#'") && !f.message().contains("'z'")), "");
        check("9f nothing else", found.size() == 4, "" + found.size());

        System.out.println(failures == 0 ? "all cases pass" : failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }
}
