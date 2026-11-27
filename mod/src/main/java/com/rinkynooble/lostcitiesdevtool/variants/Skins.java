package com.rinkynooble.lostcitiesdevtool.variants;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import mcjty.lostcities.worldgen.lost.regassets.data.BiomeMatcher;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Skins' block maps and city skin rules, compiled against the game's blocks once.
 */
public final class Skins {

    private Skins() {
    }

    /** A skin's block map with its keep list. */
    public static final class Compiled {
        private final List<States.Match> keys = new ArrayList<>();
        private final List<String> targets = new ArrayList<>();
        private final Set<Character> keepChars = new HashSet<>();
        private final Set<Block> keepBlocks = new HashSet<>();
        final List<String> unknown = new ArrayList<>();

        boolean isEmpty() {
            return keys.isEmpty();
        }

        /** The state the map gives a block, the same state where nothing matches. */
        public BlockState apply(BlockState s) {
            if (keepBlocks.contains(s.getBlock())) {
                return s;
            }
            for (int i = 0; i < keys.size(); i++) {
                if (keys.get(i).test(s)) {
                    return States.replace(s, targets.get(i));
                }
            }
            return s;
        }

        /** As {@link #apply(BlockState)}, leaving a kept palette character alone. */
        public BlockState apply(char c, BlockState s) {
            return keepChars.contains(c) ? s : apply(s);
        }
    }

    private static final Map<VariantKeys.Skin, Compiled> COMPILED =
            java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    static void clear() {
        COMPILED.clear();
        RULES.clear();
    }

    public static Compiled compile(VariantKeys.Skin skin) {
        Compiled c = COMPILED.get(skin);
        if (c != null) {
            return c;
        }
        c = new Compiled();
        for (Map.Entry<String, String> e : skin.map().entrySet()) {
            States.Match m = States.match(e.getKey());
            if (m == null || States.state(e.getValue()) == null) {
                c.unknown.add(m == null ? e.getKey() : e.getValue());
                continue;
            }
            c.keys.add(m);
            c.targets.add(e.getValue());
        }
        for (String k : skin.keep()) {
            if (k.length() == 1) {
                c.keepChars.add(k.charAt(0));
            } else {
                BlockState s = States.state(k);
                if (s != null) {
                    c.keepBlocks.add(s.getBlock());
                }
            }
        }
        COMPILED.put(skin, c);
        return c;
    }

    /** A city skin rule, compiled. */
    public static final class Rule {
        final VariantKeys.Rule source;
        final List<States.Match> match = new ArrayList<>();
        private final Map<RegistryAccess, BiomeMatcher> biomes = new WeakHashMap<>();

        Rule(VariantKeys.Rule source) {
            this.source = source;
            for (String m : source.match()) {
                States.Match c = States.match(m);
                if (c != null) {
                    match.add(c);
                }
            }
        }

        boolean matches(char c, BlockState s) {
            if (!source.chars().isEmpty() && !source.chars().contains(c)) {
                return false;
            }
            if (source.match().isEmpty()) {
                return true;
            }
            for (States.Match m : match) {
                if (m.test(s)) {
                    return true;
                }
            }
            return false;
        }

        boolean floor(int floor) {
            return floor >= source.minFloor() && floor <= source.maxFloor();
        }

        /** Whether the rule reaches an instance known by these ids and groups. */
        boolean building(Set<String> names) {
            for (String n : names) {
                if (source.exclude().contains(n)) {
                    return false;
                }
            }
            if (source.buildings().isEmpty()) {
                return true;
            }
            for (String n : names) {
                if (source.buildings().contains(n)) {
                    return true;
                }
            }
            return false;
        }

        boolean biome(RegistryAccess access, @Nullable Holder<Biome> biome) {
            JsonObject json = source.biomes();
            if (json == null) {
                return true;
            }
            if (biome == null) {
                return false;
            }
            BiomeMatcher m;
            synchronized (biomes) {
                m = biomes.get(access);
                if (m == null) {
                    m = BiomeMatcher.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, access), json)
                            .result().orElse(BiomeMatcher.ANY);
                    biomes.put(access, m);
                }
            }
            return m.test(biome);
        }

        /** The replacement chosen for a roll in [0, 1). */
        String target(double u) {
            float[] w = new float[source.to().size()];
            for (int i = 0; i < w.length; i++) {
                w[i] = source.to().get(i).factor();
            }
            return source.to().get(VariantKeys.pickWeighted(w, u)).block();
        }
    }

    private static final Map<List<VariantKeys.Rule>, List<Rule>> RULES =
            java.util.Collections.synchronizedMap(new IdentityHashMap<>());

    public static List<Rule> rules(List<VariantKeys.Rule> rules) {
        List<Rule> c = RULES.get(rules);
        if (c == null) {
            c = new ArrayList<>();
            for (VariantKeys.Rule r : rules) {
                c.add(new Rule(r));
            }
            c = List.copyOf(c);
            RULES.put(rules, c);
        }
        return c;
    }
}
