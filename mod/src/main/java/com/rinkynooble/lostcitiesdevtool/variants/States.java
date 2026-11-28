package com.rinkynooble.lostcitiesdevtool.variants;

import com.mojang.datafixers.util.Either;
import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Block state work the variants need: matching a block against a key, replacing
 * one block with another while keeping what still applies, and turning.
 */
public final class States {

    /** Blocks that keep their authored facing when a building turns. */
    public static final TagKey<Block> KEEP_FACING = TagKey.create(Registries.BLOCK,
            new ResourceLocation("lostcities_devtool", "keep_facing"));
    /**
     * Blocks whose {@code facing} property is turned by name whatever their own
     * {@code rotate()} does: for a block that turns, but wrongly. A block whose
     * {@code rotate()} does nothing is turned by name without the tag.
     */
    public static final TagKey<Block> TURN_FACING = TagKey.create(Registries.BLOCK,
            new ResourceLocation("lostcities_devtool", "turn_facing"));
    /** Blocks settled after generation besides panes, bars, fences, walls and stairs. */
    public static final TagKey<Block> SETTLE = TagKey.create(Registries.BLOCK,
            new ResourceLocation("lostcities_devtool", "settle"));

    private States() {
    }

    // ------------------------------------------------------------------ matching

    /** A compiled key: a block, a block with some properties, or a tag. */
    public record Match(@Nullable Block block, Map<String, String> props, @Nullable TagKey<Block> tag) {
        public boolean test(BlockState s) {
            if (tag != null) {
                return s.is(tag);
            }
            if (block == null || s.getBlock() != block) {
                return false;
            }
            for (Map.Entry<String, String> e : props.entrySet()) {
                Property<?> p = s.getBlock().getStateDefinition().getProperty(e.getKey());
                if (p == null || !name(s, p).equals(e.getValue())) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final Map<String, Optional<Match>> MATCHES = new ConcurrentHashMap<>();
    private static final Map<String, Optional<BlockState>> STATES = new ConcurrentHashMap<>();
    private static final Map<String, Optional<Map<String, String>>> PROPS = new ConcurrentHashMap<>();

    static void clear() {
        MATCHES.clear();
        STATES.clear();
        PROPS.clear();
    }

    /** A key as a matcher, or null where it names no block or tag in this game. */
    @Nullable
    public static Match match(String key) {
        return MATCHES.computeIfAbsent(key, States::compile).orElse(null);
    }

    private static Optional<Match> compile(String key) {
        try {
            Either<BlockStateParser.BlockResult, BlockStateParser.TagResult> r =
                    BlockStateParser.parseForTesting(BuiltInRegistries.BLOCK.asLookup(), key, false);
            if (r.left().isPresent()) {
                BlockStateParser.BlockResult b = r.left().get();
                Map<String, String> props = new LinkedHashMap<>();
                for (Map.Entry<Property<?>, Comparable<?>> e : b.properties().entrySet()) {
                    props.put(e.getKey().getName(), valueName(e.getKey(), e.getValue()));
                }
                return Optional.of(new Match(b.blockState().getBlock(), props, null));
            }
            HolderSet<Block> set = r.right().get().tag();
            Optional<TagKey<Block>> tag = set.unwrapKey();
            return tag.map(t -> new Match(null, Map.of(), t));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** A state string as a state, or null where it names no block. */
    @Nullable
    public static BlockState state(String s) {
        return STATES.computeIfAbsent(s, k -> {
            try {
                return Optional.of(BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), k, false)
                        .blockState());
            } catch (Exception e) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    /** The properties a state string names, by name. */
    /**
     * The properties a state string names, by name, in the order it writes them.
     *
     * <p>Read from the text, not from the parser's result: the parser keeps them in a
     * hash map keyed by property object, whose order changes from one run of the game
     * to the next, and a turned command then came back with its properties in a
     * different order each time (check-variants case 1 caught it).
     */
    private static Map<String, String> named(String s) {
        return PROPS.computeIfAbsent(s, k -> {
            if (state(k) == null) {
                return Optional.empty();
            }
            Map<String, String> m = new LinkedHashMap<>();
            int open = k.indexOf('[');
            int close = k.lastIndexOf(']');
            if (open >= 0 && close > open) {
                for (String pair : k.substring(open + 1, close).split(",")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        m.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                    }
                }
            }
            return Optional.of(m);
        }).orElse(Map.of());
    }

    // ------------------------------------------------------------------ replacing

    /**
     * {@code from} as the block {@code to} names, keeping every property the two
     * share by name and value (facing, half, waterlogged), then applying the ones
     * {@code to} writes out. The same state where {@code to} names no block.
     */
    public static BlockState replace(BlockState from, String to) {
        BlockState target = state(to);
        if (target == null) {
            return from;
        }
        if (target.getBlock() == from.getBlock() && named(to).isEmpty()) {
            return from;
        }
        BlockState out = target.getBlock().defaultBlockState();
        for (Property<?> p : from.getProperties()) {
            out = carry(out, p.getName(), name(from, p));
        }
        for (Map.Entry<String, String> e : named(to).entrySet()) {
            out = carry(out, e.getKey(), e.getValue());
        }
        return out;
    }

    private static BlockState carry(BlockState s, String name, String value) {
        Property<?> p = s.getBlock().getStateDefinition().getProperty(name);
        if (p == null) {
            return s;
        }
        return set(s, p, value);
    }

    private static <T extends Comparable<T>> BlockState set(BlockState s, Property<T> p, String value) {
        Optional<T> v = p.getValue(value);
        return v.isPresent() ? s.setValue(p, v.get()) : s;
    }

    static String name(BlockState s, Property<?> p) {
        return valueName(p, s.getValue(p));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String valueName(Property p, Comparable v) {
        return p.getName(v);
    }

    // ------------------------------------------------------------------ turning

    public static Rotation rotation(int quarters) {
        return switch (Math.floorMod(quarters, 4)) {
            case 1 -> Rotation.CLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /**
     * A state after {@code quarters} clockwise quarter turns, by the game's own
     * {@code BlockState.rotate}, except blocks tagged {@code keep_facing}, and with
     * {@code turn_facing} blocks turned by their {@code facing} name. Where the
     * block's {@code rotate()} gives the state back unchanged, by its property names.
     */
    public static BlockState turn(BlockState s, int quarters) {
        int q = Math.floorMod(quarters, 4);
        if (q == 0 || s.isAir()) {
            return s;
        }
        if (s.is(KEEP_FACING)) {
            return s;
        }
        if (s.is(TURN_FACING)) {
            Property<?> p = s.getBlock().getStateDefinition().getProperty("facing");
            if (p != null) {
                return set(s, p, VariantKeys.turnSideName(name(s, p), q));
            }
            return s;
        }
        BlockState t = s.rotate(rotation(q));
        return t == s ? byName(s, q) : t;
    }

    private static final String[] SIDE_NAMES = {"north", "east", "south", "west"};

    /**
     * A turn by property names, for a block whose own {@code rotate()} does nothing,
     * as many modded blocks that name a way to face do. A side in {@code facing} or
     * {@code horizontal_facing}, an {@code axis} of x or z, a sixteen-step
     * {@code rotation}, and the values of {@code north}, {@code east}, {@code south}
     * and {@code west} passed round.
     *
     * <p>FastPaintings' painting is one: left facing as written in a building turned
     * 270, a two-wide painting's second block stands behind its first, and Lost
     * Cities' neighbour correction then takes the first for a painting off its wall.
     */
    static BlockState byName(BlockState s, int q) {
        if (s.getValues().isEmpty()) {
            return s;
        }
        BlockState t = s;
        for (Property<?> p : s.getProperties()) {
            String v = name(s, p);
            switch (p.getName()) {
                case "facing", "horizontal_facing" -> t = set(t, p, VariantKeys.turnSideName(v, q));
                case "axis" -> {
                    if ((q & 1) == 1 && (v.equals("x") || v.equals("z"))) {
                        t = set(t, p, v.equals("x") ? "z" : "x");
                    }
                }
                case "rotation" -> {
                    // A sign's, banner's or head's sixteen steps; any other kind of value is left alone.
                    if (p instanceof IntegerProperty && p.getPossibleValues().size() == 16) {
                        t = set(t, p, String.valueOf(Math.floorMod(Integer.parseInt(v) + 4 * q, 16)));
                    }
                }
                default -> {
                }
            }
        }
        Property<?>[] sides = new Property<?>[4];
        String[] values = new String[4];
        for (int i = 0; i < 4; i++) {
            sides[i] = s.getBlock().getStateDefinition().getProperty(SIDE_NAMES[i]);
            if (sides[i] == null || sides[i].getValueClass() != sides[0].getValueClass()) {
                return t;
            }
            values[i] = name(s, sides[i]);
        }
        for (int i = 0; i < 4; i++) {
            t = set(t, sides[(i + q) % 4], values[i]);
        }
        return t;
    }

    private static boolean isSide(String v) {
        Direction d = Direction.byName(v);
        return d != null && d.getAxis().isHorizontal();
    }

    private static final Pattern STATE = Pattern.compile("([a-z0-9_.\\-]+:[a-z0-9_./\\-]+)\\[([^\\]]*)\\]");

    /**
     * Turn every {@code ns:id[...]} state a command names. A property named by a
     * side moves to the turned side; every other one takes the value the turned
     * state has. Only the properties the command wrote are written back, as it read.
     */
    public static String turnCommandStates(String command, int quarters) {
        int q = Math.floorMod(quarters, 4);
        if (q == 0) {
            return command;
        }
        Matcher m = STATE.matcher(command);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String whole = m.group();
            BlockState s = state(whole);
            if (s == null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(whole));
                continue;
            }
            BlockState t = turn(s, q);
            StringBuilder props = new StringBuilder();
            for (String key : named(whole).keySet()) {
                String turnedKey = isSide(key) ? VariantKeys.turnSideName(key, q) : key;
                Property<?> p = t.getBlock().getStateDefinition().getProperty(turnedKey);
                if (p == null) {
                    continue;
                }
                if (props.length() > 0) {
                    props.append(',');
                }
                props.append(turnedKey).append('=').append(name(t, p));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "[" + props + "]"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Apply a skin's block map to the states a command names. */
    public static String mapCommandStates(String command, Skins.Compiled map) {
        Matcher m = Pattern.compile("([a-z0-9_.\\-]+:[a-z0-9_./\\-]+)(\\[[^\\]]*\\])?").matcher(command);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String whole = m.group();
            BlockState s = state(whole);
            if (s == null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(whole));
                continue;
            }
            BlockState t = map.apply(s);
            if (t == s) {
                m.appendReplacement(sb, Matcher.quoteReplacement(whole));
                continue;
            }
            String id = BuiltInRegistries.BLOCK.getKey(t.getBlock()).toString();
            StringBuilder props = new StringBuilder();
            for (String key : named(whole).keySet()) {
                Property<?> p = t.getBlock().getStateDefinition().getProperty(key);
                if (p == null) {
                    continue;
                }
                if (props.length() > 0) {
                    props.append(',');
                }
                props.append(key).append('=').append(name(t, p));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    m.group(2) == null ? id : id + "[" + props + "]"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

}
