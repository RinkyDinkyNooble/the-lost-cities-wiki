package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import it.unimi.dsi.fastutil.chars.Char2ObjectMap;
import it.unimi.dsi.fastutil.chars.Char2ObjectOpenHashMap;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.worldgen.ChunkDriver;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * What one building floor is generated with: which way it faces, the skins it
 * wears and the city rules that reach it, and how its connected blocks are placed.
 *
 * <p>Set around each floor Lost Cities lays in {@code generateBuilding}, and each
 * part of a scattered unit, and read by the hooks inside {@code generatePart}. Absent for every part a building lays
 * with no DevTool key in play, which then generates exactly as Lost Cities has it.
 */
public final class GenContext {

    private static final ThreadLocal<GenContext> CURRENT = new ThreadLocal<>();

    /** What the part being laid on this thread is laid with, or null where Lost Cities lays it alone. */
    @Nullable
    public static GenContext current() {
        return CURRENT.get();
    }

    /** Lay a part in a context, or as Lost Cities does where it is null. */
    public static int laying(@Nullable GenContext ctx, IntSupplier part) {
        if (ctx == null) {
            return part.getAsInt();
        }
        GenContext previous = CURRENT.get();
        CURRENT.set(ctx);
        try {
            return part.getAsInt();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /**
     * What every floor of one instance shares, worked out once per chunk.
     *
     * @param layers    the skins worn above the part's own, widest level first
     * @param partSkins whether parts may wear their own skins: not in a scattered unit
     *                  whose file switches skins off
     * @param declares  whether any key is in play for every part, whatever the part declares
     */
    public record Instance(int quarters, int originX, int originZ, @Nullable String skin,
                           List<VariantKeys.Skin> layers, boolean partSkins,
                           List<Skins.Rule> rules, String[] targets,
                           @Nullable VariantKeys.Connections connections, boolean declares) {

        /** An instance no key reaches. */
        static Instance plain(int quarters, int originX, int originZ) {
            return new Instance(quarters, originX, originZ, null, List.of(), true, List.of(), new String[0],
                    null, false);
        }

        /**
         * @param whole whether it is turned block by block, rather than not at all or as
         *              Lost Cities turns a unit to its road
         */
        static Instance of(int quarters, boolean whole, int originX, int originZ, VariantKeys.Keys keys,
                           VariantKeys.Worn worn, List<Skins.Rule> rules, String[] targets) {
            boolean declares = whole || !rules.isEmpty() || worn.layers().stream().anyMatch(s -> !s.isBase())
                    || (keys.connections() != null && keys.connections() != VariantKeys.Connections.LOSTCITIES);
            return new Instance(quarters, originX, originZ, worn.name(), worn.layers(), keys.partSkins(),
                    rules, targets, keys.connections(), declares);
        }
    }

    private final BuildingInfo info;
    private final Instance instance;
    @Nullable
    private final VariantKeys.Skin partSkin;
    private final VariantKeys.Connections connections;
    private final List<Skins.Compiled> maps = new ArrayList<>();
    private final List<Integer> ruleIndex = new ArrayList<>();
    private final boolean commands;
    private final List<Skins.Compiled> commandMaps = new ArrayList<>();
    // A part repeats a few dozen states over its thousands of cells, and neither answer
    // depends on the cell. A context lives for one part, so these never go stale.
    private final Map<BlockState, BlockState> turned = new IdentityHashMap<>();
    private final Char2ObjectMap<Map<BlockState, BlockState>> mapped = new Char2ObjectOpenHashMap<>();

    private GenContext(BuildingInfo info, Instance instance, int floor,
                       @Nullable VariantKeys.Skin partSkin, VariantKeys.Connections connections) {
        this.info = info;
        this.instance = instance;
        this.partSkin = partSkin;
        this.connections = connections;
        List<VariantKeys.Skin> worn = new ArrayList<>(instance.layers);
        worn.add(partSkin);
        for (VariantKeys.Skin s : worn) {
            if (s != null && !s.map().isEmpty()) {
                Skins.Compiled c = Skins.compile(s);
                if (!c.unknown.isEmpty()) {
                    Variants.warnOnce("skin:" + s.name() + c.unknown,
                            "DevTool skin '" + s.name() + "' names blocks this game does not have: " + c.unknown);
                }
                if (!c.isEmpty()) {
                    maps.add(c);
                    if (s.commands()) {
                        commandMaps.add(c);
                    }
                }
            }
        }
        commands = instance.quarters != 0 || !commandMaps.isEmpty();
        for (int i = 0; i < instance.rules.size(); i++) {
            if (instance.rules.get(i).floor(floor)) {
                ruleIndex.add(i);
            }
        }
    }

    public int quarters() {
        return instance.quarters;
    }

    /**
     * The context for one floor of a city building, or null where nothing the DevTool
     * reads applies to it.
     *
     * @param height the y the floor is laid at
     */
    @Nullable
    public static GenContext of(BuildingInfo info, IBuildingPart part, int height) {
        if (!Config.variants()) {
            return null;
        }
        return of(info, instance(info), part, Math.floorDiv(height - info.getCityGroundLevel(), 6));
    }

    /**
     * The context for one part of an instance.
     *
     * @param floor which floor it is, for the city rules that ask
     */
    @Nullable
    static GenContext of(BuildingInfo info, Instance inst, IBuildingPart part, int floor) {
        String partId = Variants.qualify(part.getName());
        VariantKeys.Asset pa = VariantData.part(partId);
        VariantKeys.Skin partSkin = inst.partSkins && !pa.skins().isEmpty() ? partSkin(info, inst, pa, partId) : null;
        VariantKeys.Connections conn = pa.connections() != null ? pa.connections() : inst.connections;
        if (conn == null) {
            conn = VariantKeys.Connections.LOSTCITIES;
        }
        boolean wears = partSkin != null && !partSkin.isBase();
        if (!inst.declares && !wears && conn == VariantKeys.Connections.LOSTCITIES) {
            return null;
        }
        return new GenContext(info, inst, floor, partSkin, conn);
    }

    /**
     * The skin a part wears. Under an instance skin, the part's entry of that name,
     * or its base look where it has none; a part marked {@code "skinmode": "own"},
     * or one in an instance with no skin list, rolls its own list, seeded by the
     * instance and the part's name so two parts can differ and a part's look is the
     * same on every floor it fills.
     */
    @Nullable
    private static VariantKeys.Skin partSkin(BuildingInfo info, Instance inst, VariantKeys.Asset pa, String partId) {
        if (inst.skin != null && !pa.ownSkin()) {
            return pa.skin(inst.skin);
        }
        return VariantKeys.pickSkin(pa.skins(), VariantKeys.roll(info.provider.getSeed(),
                Variants.PART_SKIN, inst.originX, inst.originZ, VariantKeys.name(partId)));
    }

    /** The instance view of a chunk, cached on its plan. */
    public static Instance instance(BuildingInfo info) {
        VariantHolder h = (VariantHolder) info;
        Object o = h.lostcitiesdevtool$variant();
        if (o instanceof Instance i) {
            return i;
        }
        Instance i = compute(info);
        h.lostcitiesdevtool$setVariant(i);
        return i;
    }

    private static Instance compute(BuildingInfo info) {
        long seed = info.provider.getSeed();
        int ox = info.coord.chunkX();
        int oz = info.coord.chunkZ();
        if (info.multiBuildingPos != null && info.multiBuildingPos.isMulti()) {
            ox -= info.multiBuildingPos.x();
            oz -= info.multiBuildingPos.z();
        }
        if (!Config.variants()) {
            // Switched off: as Lost Cities has it, and what census, look and verify then report.
            return Instance.plain(0, ox, oz);
        }
        int quarters = Variants.quarters(info);
        String buildingId = info.buildingType == null ? "" : info.buildingType.getId().toString();
        VariantKeys.Asset ba = VariantData.building(buildingId);
        VariantKeys.Asset ma = info.multiBuilding == null ? null : VariantData.multi(Variants.multiId(info.multiBuilding));

        VariantKeys.Keys keys = VariantKeys.Keys.of(VariantKeys.Scattered.NONE, ma, ba);
        VariantKeys.Worn worn = VariantKeys.wear(VariantKeys.roll(seed, Variants.SKIN, ox, oz), keys.skins());

        boolean rulesOn = ba.skinRules() && (ma == null || ma.skinRules())
                && worn.layers().stream().noneMatch(VariantKeys.Skin::fin);
        List<Skins.Rule> rules = List.of();
        String[] targets = new String[0];
        if (rulesOn && info.getCityStyle() != null) {
            VariantKeys.Style st = VariantData.style(info.getCityStyle().getId().toString());
            if (st != null && st.rules() != null && !st.rules().isEmpty()) {
                String group = info.multiBuilding != null
                        ? Variants.multiGroup(Variants.multiId(info.multiBuilding)) : Variants.buildingGroup(buildingId);
                String instanceId = info.multiBuilding != null ? Variants.multiId(info.multiBuilding) : buildingId;
                Holder<Biome> biome = biome(info, ox, oz);
                List<Skins.Rule> all = Skins.rules(st.rules());
                List<Skins.Rule> kept = new ArrayList<>();
                List<String> chosen = new ArrayList<>();
                for (int i = 0; i < all.size(); i++) {
                    Skins.Rule r = all.get(i);
                    if (!r.building(new java.util.LinkedHashSet<>(List.of(instanceId, group, buildingId,
                            Variants.buildingGroup(buildingId))))) {
                        continue;
                    }
                    if (!r.biome(info.provider.getWorld().registryAccess(), biome)) {
                        continue;
                    }
                    kept.add(r);
                    chosen.add(r.target(VariantKeys.roll(seed, Variants.RULE, ox, oz, i)));
                }
                rules = List.copyOf(kept);
                targets = chosen.toArray(new String[0]);
            }
        }
        return Instance.of(quarters, quarters != 0, ox, oz, keys, worn, rules, targets);
    }

    /**
     * The biome at the instance's first chunk, from the biome source rather than the
     * generating region, which holds only the chunks around the one being generated.
     */
    @Nullable
    private static Holder<Biome> biome(BuildingInfo info, int ox, int oz) {
        try {
            ServerLevel level = info.provider.getWorld().getLevel();
            ServerChunkCache cache = level.getChunkSource();
            ChunkGenerator gen = cache.getGenerator();
            int y = info.getCityGroundLevel();
            return gen.getBiomeSource().getNoiseBiome(QuartPos.fromBlock((ox << 4) + 8), QuartPos.fromBlock(y),
                    QuartPos.fromBlock((oz << 4) + 8), cache.randomState().sampler());
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ the hooks' work

    /** The palette a floor is laid with: Lost Cities' merge with the skins' palettes laid over it. */
    public CompiledPalette palette(IBuildingPart part) {
        var world = info.provider.getWorld();
        CompiledPalette p = info.getCompiledPalette();
        for (VariantKeys.Skin s : instance.layers) {
            p = overlay(p, s);
        }
        Palette local = part.getLocalPalette(world);
        if (local != null) {
            p = new CompiledPalette(p, local);
        }
        p = overlay(p, partSkin);
        return p;
    }

    private CompiledPalette overlay(CompiledPalette p, @Nullable VariantKeys.Skin s) {
        if (s == null || s.palette() == null) {
            return p;
        }
        ResourceLocation id = ResourceLocation.tryParse(Variants.qualify(s.palette()));
        if (id == null || !Variants.declared(info.provider.getWorld(), CustomRegistries.PALETTE_REGISTRY_KEY, id)) {
            Variants.warnOnce("palette:" + s.palette(), "DevTool skin '" + s.name()
                    + "' names palette '" + s.palette() + "', which Lost Cities does not have");
            return p;
        }
        return new CompiledPalette(p, AssetRegistries.PALETTES.get(info.provider.getWorld(), id));
    }

    /** The state a palette character becomes: skin maps, then the first city rule that matches. */
    @Nullable
    public BlockState map(char c, @Nullable BlockState s) {
        if (s == null || (maps.isEmpty() && ruleIndex.isEmpty())) {
            return s;
        }
        Map<BlockState, BlockState> known = mapped.get(c);
        if (known == null) {
            known = new IdentityHashMap<>();
            mapped.put(c, known);
        }
        BlockState to = known.get(s);
        if (to == null) {
            to = replaced(c, s);
            known.put(s, to);
        }
        return to;
    }

    private BlockState replaced(char c, BlockState s) {
        for (Skins.Compiled m : maps) {
            s = m.apply(c, s);
        }
        for (int i : ruleIndex) {
            Skins.Rule r = instance.rules.get(i);
            if (r.matches(c, s)) {
                return States.replace(s, instance.targets[i]);
            }
        }
        return s;
    }

    /** A placed state, turned. Every block through the game's own rotate, not only Lost Cities' tag. */
    public BlockState turn(BlockState s) {
        BlockState to = turned.get(s);
        if (to == null) {
            to = States.turn(s, instance.quarters);
            turned.put(s, to);
        }
        return to;
    }

    /**
     * Place a state by this context's `connections`, at the driver's position and without
     * moving it.
     *
     * @return whether it is placed. Otherwise Lost Cities' own call places it, and it is
     *         queued first where it settles
     */
    public boolean place(ChunkDriver driver, BlockState state) {
        if (connections == VariantKeys.Connections.KEEP) {
            ((KeptDriver) driver).lostcitiesdevtool$keep(state);
            return true;
        }
        if (connections == VariantKeys.Connections.SETTLE && Settle.settles(state)) {
            Settle.enqueue(info.provider.getWorld().getLevel(), driver.getCurrentCopy());
        }
        return false;
    }

    /** A command block's command, its positions and states turned and its skin applied. */
    public String command(String cmd) {
        if (!commands) {
            return cmd;
        }
        for (Skins.Compiled m : commandMaps) {
            cmd = States.mapCommandStates(cmd, m);
        }
        if (instance.quarters != 0) {
            cmd = States.turnCommandStates(VariantKeys.turnCommandGeometry(cmd, instance.quarters),
                    instance.quarters);
        }
        return cmd;
    }
}
