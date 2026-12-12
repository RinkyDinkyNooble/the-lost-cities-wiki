import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rinkynooble.lostcitiesdevtool.core.AssetText;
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

    /**
     * KubeJS 2001.6.5's holder of a generated file's bytes, as its Lazy and GeneratedData
     * have it: filled by a reader, and emptied by it once it has its stream.
     */
    static final class Emptied {
        private byte[] value;
        private boolean cached;

        byte[] get() {
            if (cached) {
                // Held open a moment, so two readers in it at once is common and not a rare accident.
                Thread.yield();
                return value;
            }
            value = "{\n}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            cached = true;
            Thread.yield();
            return value;
        }

        java.io.InputStream open() {
            java.io.InputStream in = new java.io.ByteArrayInputStream(get());
            value = null;
            cached = false;
            return in;
        }
    }

    interface Read {
        String text(Emptied file) throws java.io.IOException;
    }

    /** How many of many reads by two threads at once, each pair of one file, fail or come back wrong. */
    static int lost(Read read) throws InterruptedException {
        java.util.concurrent.atomic.AtomicInteger lost = new java.util.concurrent.atomic.AtomicInteger();
        Emptied[] files = new Emptied[200];
        for (int i = 0; i < files.length; i++) {
            files[i] = new Emptied();
        }
        Runnable reader = () -> {
            for (int round = 0; round < 2000; round++) {
                try {
                    if (!"{\n}".equals(read.text(files[round % files.length]))) {
                        lost.incrementAndGet();
                    }
                } catch (Exception e) {
                    lost.incrementAndGet();
                }
            }
        };
        Thread a = new Thread(reader);
        Thread b = new Thread(reader);
        a.start();
        b.start();
        a.join();
        b.join();
        return lost.get();
    }

    public static void main(String[] args) throws Exception {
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
                    int tx = VariantKeys.turnedSize(q, 3, 2);
                    int tz = VariantKeys.turnedSize(q, 2, 3);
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

        // 10. Scattered files: written and off is not the same as not written.
        p.clear();
        VariantKeys.Scattered nothing = VariantKeys.scattered(json("{\"rotatable\":true}"), p);
        check("10a absent keys are null", nothing == VariantKeys.Scattered.NONE && nothing.rotations() == null
                && nothing.skins() == null && nothing.connections() == null && p.isEmpty(), p.toString());
        VariantKeys.Scattered off = VariantKeys.scattered(json("{\"rotations\":[0],\"skins\":[],\"connections\":\"lostcities\"}"), p);
        check("10b written and off is kept", off.rotations() != null && !off.rotations().turns() && off.skins() != null
                && off.skins().isEmpty() && off.connections() == VariantKeys.Connections.LOSTCITIES && p.isEmpty(), p.toString());
        VariantKeys.Scattered empty = VariantKeys.scattered(json("{\"rotations\":[]}"), p);
        check("10c an empty list is off, and no mistake", empty.rotations() != null && !empty.rotations().turns()
                && p.isEmpty(), p.toString());
        VariantKeys.Scattered wrong = VariantKeys.scattered(json("{\"rotations\":\"yes\",\"skins\":3,\"connections\":\"no\"}"), p);
        check("10d a bad value is named and off", p.size() == 3 && wrong.rotations() != null && !wrong.rotations().turns()
                && wrong.skins() != null && wrong.connections() == VariantKeys.Connections.LOSTCITIES, p.toString());

        VariantKeys.Skin outer = new VariantKeys.Skin("red", 1, null, Map.of("a", "b"), java.util.Set.of(), false, false);
        VariantKeys.Skin inner = new VariantKeys.Skin("red", 1, null, Map.of("c", "d"), java.util.Set.of(), false, false);
        VariantKeys.Skin other = new VariantKeys.Skin("blue", 1, null, Map.of("e", "f"), java.util.Set.of(), false, false);
        check("10e the widest list picks, narrower ones follow its name",
                VariantKeys.wear(0.5, List.of(List.of(outer), List.of(), List.of(other, inner))).layers().equals(List.of(outer, inner))
                && VariantKeys.wear(0.1, List.of(List.of(), List.of(other, inner))).layers().equals(List.of(other))
                && VariantKeys.wear(0.5, List.of(List.of(), List.of())).name() == null, "");

        VariantKeys.Asset many = VariantKeys.asset(json("{\"rotations\":[90],\"connections\":\"keep\",\"skins\":[{\"name\":\"m\"}]}"), p);
        VariantKeys.Asset one = VariantKeys.asset(json("{\"rotations\":[180],\"connections\":\"settle\",\"skins\":[{\"name\":\"b\"}]}"), p);
        VariantKeys.Keys city = VariantKeys.Keys.of(VariantKeys.Scattered.NONE, many, one);
        check("10f in a multibuilding: its turn, its skin first, the building's connections", city.rotations().pick(0.5) == 1
                && city.skins().stream().mapToInt(List::size).sum() == 2 && city.skins().get(1).get(0).name().equals("m")
                && city.connections() == VariantKeys.Connections.SETTLE && city.partSkins(), "");
        check("10g a multibuilding that declares nothing does not take its chunk's turn",
                !VariantKeys.Keys.of(VariantKeys.Scattered.NONE, VariantKeys.Asset.NONE, one).rotations().turns()
                && VariantKeys.Keys.of(VariantKeys.Scattered.NONE, null, one).rotations().pick(0.5) == 2, "");
        VariantKeys.Keys switched = VariantKeys.Keys.of(off, many, one);
        check("10h a scattered file switches all three off, the parts' skins too", !switched.rotations().turns()
                && switched.skins().isEmpty() && !switched.partSkins()
                && switched.connections() == VariantKeys.Connections.LOSTCITIES, "");
        check("10i what changes how a thing is laid", many.lays() && !off.lays() && !nothing.lays()
                && !VariantKeys.asset(json("{\"group\":\"g\",\"connections\":\"lostcities\"}"), p).lays(), "");

        Map<String, Map<String, JsonObject>> sc = new HashMap<>();
        for (String k : new String[]{"buildings", "multibuildings", "parts", "scattered", "worldstyles"}) {
            sc.put(k, new HashMap<>());
        }
        sc.get("worldstyles").put("t:w", json("{\"scattered\":{\"list\":[{\"name\":\"t:road\",\"nearhighway\":true},"
                + "{\"name\":\"t:both\",\"nearhighway\":true},{\"name\":\"t:both\"},{\"name\":\"t:pair\"}]}}"));
        sc.get("scattered").put("t:road", json("{\"rotations\":[90],\"buildings\":[\"t:r\"]}"));
        sc.get("scattered").put("t:both", json("{\"rotations\":[90],\"group\":\"x\",\"buildings\":[\"t:b\"]}"));
        sc.get("scattered").put("t:pair", json("{\"rotations\":[180],\"multibuilding\":\"t:m\"}"));
        sc.get("multibuildings").put("t:m", json("{\"dimx\":2,\"dimz\":1,\"buildings\":[[\"t:m1\"],[\"t:m2\"]]}"));
        for (String b : new String[]{"r", "b", "m1", "m2"}) {
            sc.get("buildings").put("t:" + b, json("{\"parts\":[{\"part\":\"t:p_" + b + "\"}]}"));
            sc.get("parts").put("t:p_" + b, json("{\"xsize\":10,\"zsize\":16}"));
        }
        CrossChecks.Assets units = new CrossChecks.Assets(sc);
        check("11a a scattered file's turn reaches its buildings, not one only beside roads",
                CrossChecks.turning(units).equals(java.util.Set.of("t:b", "t:m1", "t:m2")), CrossChecks.turning(units).toString());
        List<Finding> said = CrossChecks.run(units);
        for (Finding f : said) {
            System.out.println("       " + f.severity() + " " + f.file() + ": " + f.message());
        }
        check("11b rotations only ever beside a highway", said.stream().filter(f -> f.message().contains("nearhighway"))
                .allMatch(f -> f.file().contains("road")) && said.stream().anyMatch(f -> f.file().contains("scattered/road")), "");
        check("11c a key that does nothing there", said.stream().anyMatch(f -> f.file().contains("scattered/both")
                && f.message().contains("`group`")), "");
        check("11d narrow parts that now move, and nothing else", said.size() == 5, "" + said.size());
        sc.get("scattered").put("t:road", json("{\"rotatable\":true,\"rotations\":[90],\"buildings\":[\"t:r\"]}"));
        sc.get("buildings").put("t:r", json("{\"skins\":[{\"name\":\"x\",\"palette\":\"t:gone\"},{\"name\":\"y\",\"palette\":\"there\"}]}"));
        sc.put("palettes", Map.of("lostcities:there", json("{}")));
        said = CrossChecks.run(units);
        check("11e with `rotatable`, `rotations` is not called ignored", said.stream().noneMatch(f -> f.message().contains("nearhighway")), "");
        check("11f a skin's palette no pack has, and only that one", said.stream().filter(f -> f.message().contains("names palette"))
                .map(Finding::message).toList().toString().contains("t:gone") && said.size() == 5, said.toString());

        // 12. Two listeners read every file at once, and not every pack can be read so.
        int bare = 0;
        for (int i = 0; i < 50 && bare == 0; i++) {
            bare = lost(f -> new String(f.open().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        check("12a a holder emptied by its reader does lose files read plainly by two threads", bare > 0, "none lost");
        int kept = 0;
        java.util.concurrent.atomic.AtomicInteger opens = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        for (int i = 0; i < 50; i++) {
            kept += lost(f -> {
                reads.incrementAndGet();
                return AssetText.read(() -> {
                    opens.incrementAndGet();
                    return f.open();
                });
            });
        }
        check("12b and loses none read through AssetText", kept == 0, kept + " lost");
        // The tries alone would save a read that met another, so count them: none is needed.
        check("12b2 each at its first try, so one is read at a time", opens.get() == reads.get() && opens.get() > 0,
                opens + " opened for " + reads + " reads");
        int[] opened = {0};
        String third = AssetText.read(() -> {
            if (++opened[0] < 3) {
                throw new NullPointerException();
            }
            return new java.io.ByteArrayInputStream("a\r\nb".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        check("12c a read that fails is tried again", third.equals("a\nb") && opened[0] == 3, third);
        String says = "";
        try {
            AssetText.read(() -> {
                throw new NullPointerException();
            });
        } catch (java.io.IOException e) {
            says = e.getMessage();
        }
        check("12d one that never succeeds says what it met, and never only null", says.contains("NullPointerException"), says);

        System.out.println(failures == 0 ? "all cases pass" : failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }
}
