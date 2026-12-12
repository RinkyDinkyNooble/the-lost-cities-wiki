package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.mixin.ScatteredPlanAccessor;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.gen.Scattered;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.Building;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredReference;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredSettings;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Rotations, skins and connections on scattered units: buildings Lost Cities stands
 * outside its cities, one to an area.
 *
 * <p>Each key is read from the scattered file, and where that does not write it, from
 * the multibuilding or building the file places, as in a city. City styles' skin rules,
 * groups and selection modes do not reach a scattered unit.
 *
 * <p>Lost Cities plans a unit with a {@link Transform} and honours it everywhere after:
 * the multibuilding's grid, the parts' positions and the support columns. It only ever
 * sets one for a unit beside a highway, so the unit faces the road. Those keep their
 * facing. The rest take the turn rolled here.
 *
 * <p>No roll touches Lost Cities' own random. It replays a unit's draws one for one in
 * every chunk the unit covers, so one draw more would give its chunks different floors.
 */
public final class Scattering {

    private Scattering() {
    }

    // ------------------------------------------------------------------ planning

    /** The unit being planned on this thread, from the reading of its list entry to its placement. */
    private static final class Placing {
        private final String scattered;
        private final boolean highway;
        private int quarters;

        private Placing(String scattered, boolean highway) {
            this.scattered = scattered;
            this.highway = highway;
        }
    }

    private static final ThreadLocal<Placing> PLACING = new ThreadLocal<>();

    /** A plan has chosen its list entry. */
    public static void placing(ScatteredReference reference) {
        PLACING.set(new Placing(Variants.qualify(reference.getName()), reference.isNearHighway()));
    }

    /** Roll a multibuilding's turn, before its footprint is read. A unit beside a highway gets none. */
    public static int roll(MultiBuilding mb, long seed, int ax, int az) {
        Placing p = PLACING.get();
        if (p == null || p.highway || !Config.variants()) {
            return 0;
        }
        p.quarters = turn(VariantData.scattered(p.scattered), VariantData.multi(mb.getId().toString()), seed, ax, az);
        return p.quarters;
    }

    /** The turn rolled for the multibuilding being planned, now that its spot is chosen. */
    public static Transform placed() {
        Placing p = PLACING.get();
        PLACING.remove();
        return Variants.transform(p == null ? 0 : p.quarters);
    }

    /**
     * Quarter turns for the unit of one area. Rolled by the area and not by the unit's
     * corner, because a multibuilding's footprint decides where its corner can be.
     */
    private static int turn(VariantKeys.Scattered unit, @Nullable VariantKeys.Asset asset, long seed, int ax, int az) {
        VariantKeys.Rotations r = rotations(unit, asset);
        return r.turns() ? r.pick(VariantKeys.unit(VariantKeys.mix(seed, Variants.UNIT_ROT, ax, az))) : 0;
    }

    private static VariantKeys.Rotations rotations(VariantKeys.Scattered unit, @Nullable VariantKeys.Asset asset) {
        return unit.rotations() != null ? unit.rotations()
                : asset != null ? asset.rotations() : VariantKeys.Rotations.NONE;
    }

    // ------------------------------------------------------------------ one chunk of a unit

    /**
     * The unit standing on a chunk.
     *
     * @param building  the building of this chunk
     * @param multi     the multibuilding it is a chunk of, or null
     * @param highway   whether Lost Cities stood it beside a highway, facing the road
     * @param transform how it is turned, by Lost Cities or by the roll
     */
    public record Unit(BuildingInfo info, String scattered, String building, @Nullable String multi,
                       boolean highway, Transform transform, GenContext.Instance instance) {

        /** The context one of its parts is laid in, or null where it is laid as Lost Cities has it. */
        @Nullable
        public GenContext context(IBuildingPart part) {
            return Config.variants() ? GenContext.of(info, instance, part, 0) : null;
        }
    }

    /** The unit whose blocks are being laid on this thread, and what its support columns are laid with. */
    public static final class Laying {
        public final Unit unit;
        @Nullable
        public GenContext support;

        private Laying(Unit unit) {
            this.unit = unit;
        }
    }

    public static final ThreadLocal<Laying> LAYING = new ThreadLocal<>();

    /** Set where {@link #at} asks which unit stands on a chunk, so it is named and not laid. */
    private static final ThreadLocal<Unit[]> ASKING = new ThreadLocal<>();

    /**
     * A chunk of a planned unit is about to be laid.
     *
     * @return what to lay it with, or null where it was only asked about
     */
    @Nullable
    public static Laying laying(Object plan, BuildingInfo info, Building building, ScatteredSettings settings) {
        Unit unit = unit((ScatteredPlanAccessor) plan, info, building, settings.getAreasize());
        Unit[] asked = ASKING.get();
        if (asked != null) {
            asked[0] = unit;
            return null;
        }
        return new Laying(unit);
    }

    private static Unit unit(ScatteredPlanAccessor plan, BuildingInfo info, Building building, int areasize) {
        String scattered = plan.lostcitiesdevtool$scattered().getId().toString();
        String buildingId = building.getId().toString();
        MultiBuilding mb = plan.lostcitiesdevtool$multiBuilding();
        String multiId = mb == null ? null : mb.getId().toString();
        boolean highway = plan.lostcitiesdevtool$highwayHeight() != null;
        Transform transform = plan.lostcitiesdevtool$transform();
        int ox = plan.lostcitiesdevtool$tlChunkX();
        int oz = plan.lostcitiesdevtool$tlChunkZ();
        if (!Config.variants()) {
            return new Unit(info, scattered, buildingId, multiId, highway, transform,
                    new GenContext.Instance(Variants.quarters(transform), ox, oz, null, List.of(), true,
                            List.of(), new String[0], null, false));
        }
        long seed = info.provider.getSeed();
        VariantKeys.Scattered keys = VariantData.scattered(scattered);
        VariantKeys.Asset ba = VariantData.building(buildingId);
        VariantKeys.Asset ma = multiId == null ? null : VariantData.multi(multiId);
        if (mb == null && !highway) {
            // A single building is drawn after its spot, so its turn joins the plan here.
            // One chunk has no footprint to turn.
            transform = Variants.transform(turn(keys, ba, seed,
                    (info.coord.chunkX() + 2000000) / areasize, (info.coord.chunkZ() + 2000000) / areasize));
        }
        int quarters = Variants.quarters(transform);

        boolean skinned = keys.skins() == null || !keys.skins().isEmpty();
        VariantKeys.Worn worn = skinned
                ? VariantKeys.wear(VariantKeys.unit(VariantKeys.mix(seed, Variants.UNIT_SKIN, ox, oz)),
                        List.of(keys.skins() == null ? List.of() : keys.skins(), GenContext.skins(ma), GenContext.skins(ba)))
                : new VariantKeys.Worn(null, List.of());
        VariantKeys.Connections conn = keys.connections() != null ? keys.connections()
                : GenContext.connections(ma, ba);
        // Where Lost Cities turned the unit to its road, any key of ours has it turned whole
        // and not only its stairs and doors. With none it is left exactly as Lost Cities has it.
        boolean declares = quarters != 0 && (!highway || !worn.layers().isEmpty()
                        || rotations(keys, mb == null ? ba : ma).turns())
                || worn.layers().stream().anyMatch(s -> !s.isBase())
                || (conn != null && conn != VariantKeys.Connections.LOSTCITIES);
        return new Unit(info, scattered, buildingId, multiId, highway, transform,
                new GenContext.Instance(quarters, ox, oz, worn.name(), worn.layers(), skinned,
                        List.of(), new String[0], conn, declares));
    }

    /**
     * The scattered unit Lost Cities stands on a chunk, or null. Asked through the same
     * call that lays one, so the answer is what generated or will.
     */
    @Nullable
    public static Unit at(IDimensionInfo provider, BuildingInfo info) {
        ScatteredSettings settings = provider.getWorldStyle().getScatteredSettings();
        if (settings == null || info.isCity || (info.outsideChunk && info.hasBuilding)
                || Scattered.avoidScattered(provider.getFeature(), info)) {
            return null;
        }
        Unit[] asked = new Unit[1];
        ASKING.set(asked);
        try {
            Scattered.generateScattered(provider.getFeature(), info, settings);
        } finally {
            ASKING.remove();
        }
        return asked[0];
    }
}
