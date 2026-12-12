package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * What one building floor is generated with: which way it faces, the skins it
 * wears and the city rules that reach it, and how its connected blocks are placed.
 *
 * <p>Set around each floor Lost Cities lays in {@code generateBuilding}, and each
 * part of a scattered unit, and read by the hooks inside {@code generatePart}. Absent for every part a building lays
 * with no DevTool key in play, which then generates exactly as Lost Cities has it.
 */
public final class GenContext {

    public static final ThreadLocal<GenContext> CURRENT = new ThreadLocal<>();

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
    }

    final BuildingInfo info;
    final Instance instance;
    final int floor;
    @Nullable
    final VariantKeys.Skin partSkin;
    public final VariantKeys.Connections connections;
    private final List<Skins.Compiled> maps = new ArrayList<>();
    private final List<Integer> ruleIndex = new ArrayList<>();
    private final boolean commands;
    private final List<Skins.Compiled> commandMaps = new ArrayList<>();

    private GenContext(BuildingInfo info, Instance instance, int floor,
                       @Nullable VariantKeys.Skin partSkin, VariantKeys.Connections connections) {
        this.info = info;
        this.instance = instance;
        this.floor = floor;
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
     * The context for one floor, or null where nothing the DevTool reads applies to
     * it.
     *
     * @param height the y the floor is laid at
     */
    @Nullable
    public static GenContext of(BuildingInfo info, IBuildingPart part, int height) {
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
        VariantKeys.Skin partSkin = null;
        VariantKeys.Connections conn = inst.connections;
        if (pa != null) {
            if (!pa.skins().isEmpty() && inst.partSkins) {
                partSkin = partSkin(info, inst, pa, partId);
            }
            if (pa.connections() != null) {
                conn = pa.connections();
            }
        }
        if (conn == null) {
            conn = VariantKeys.Connections.LOSTCITIES;
        }
        boolean wears = partSkin != null && !partSkin.isBase();
        if (!inst.declares && !wears && conn == VariantKeys.Connections.LOSTCITIES
                // A unit Lost Cities turned itself: its part's base look turns whole, as its others do.
                && (inst.quarters == 0 || partSkin == null)) {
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
    public static VariantKeys.Skin partSkin(BuildingInfo info, Instance inst, VariantKeys.Asset pa, String partId) {
        if (inst.skin != null && !pa.ownSkin()) {
            return pa.skin(inst.skin);
        }
        return VariantKeys.pickSkin(pa.skins(), VariantKeys.unit(VariantKeys.mix(info.provider.getSeed(),
                Variants.PART_SKIN, inst.originX, inst.originZ, VariantKeys.name(partId))));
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
        if (!com.rinkynooble.lostcitiesdevtool.platform.Config.variants()) {
            // Switched off: as Lost Cities has it, and what census, look and verify then report.
            return new Instance(0, ox, oz, null, List.of(), true, List.of(), new String[0], null, false);
        }
        int quarters = Variants.quarters(info);
        String buildingId = info.buildingType == null ? "" : info.buildingType.getId().toString();
        VariantKeys.Asset ba = VariantData.building(buildingId);
        VariantKeys.Asset ma = info.multiBuilding == null ? null : VariantData.multi(Variants.multiId(info.multiBuilding));

        VariantKeys.Worn worn = VariantKeys.wear(VariantKeys.unit(VariantKeys.mix(seed, Variants.SKIN, ox, oz)),
                List.of(skins(ma), skins(ba)));

        boolean rulesOn = (ba == null || ba.skinRules()) && (ma == null || ma.skinRules())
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
                    chosen.add(r.target(VariantKeys.unit(VariantKeys.mix(seed, Variants.RULE, ox, oz, i))));
                }
                rules = List.copyOf(kept);
                targets = chosen.toArray(new String[0]);
            }
        }
        VariantKeys.Connections conn = connections(ma, ba);
        boolean declares = quarters != 0 || worn.layers().stream().anyMatch(s -> !s.isBase()) || !rules.isEmpty()
                || (conn != null && conn != VariantKeys.Connections.LOSTCITIES);
        return new Instance(quarters, ox, oz, worn.name(), worn.layers(), true, rules, targets, conn, declares);
    }

    static List<VariantKeys.Skin> skins(@Nullable VariantKeys.Asset a) {
        return a == null ? List.of() : a.skins();
    }

    /** A building's `connections`, else its multibuilding's, else null. */
    @Nullable
    static VariantKeys.Connections connections(@Nullable VariantKeys.Asset multi, @Nullable VariantKeys.Asset building) {
        return building != null && building.connections() != null ? building.connections()
                : multi != null ? multi.connections() : null;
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
        Palette pal = AssetRegistries.PALETTES.get(info.provider.getWorld(), s.palette());
        if (pal == null) {
            Variants.warnOnce("palette:" + s.palette(), "DevTool skin '" + s.name()
                    + "' names palette '" + s.palette() + "', which Lost Cities does not have");
            return p;
        }
        return new CompiledPalette(p, pal);
    }

    /** The state a palette character becomes: skin maps, then the first city rule that matches. */
    @Nullable
    public BlockState map(char c, @Nullable BlockState s) {
        if (s == null) {
            return null;
        }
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
        return States.turn(s, instance.quarters);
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

    public ServerLevel level() {
        return info.provider.getWorld().getLevel();
    }
}
