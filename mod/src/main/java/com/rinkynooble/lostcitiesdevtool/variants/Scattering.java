package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.mixin.ScatteredPlanAccessor;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import mcjty.lostcities.worldgen.ChunkDriver;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.gen.Scattered;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.Building;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.ScatteredBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredReference;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredSettings;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Rotations, skins and connections on scattered units: buildings Lost Cities stands
 * outside its cities, one to an area.
 *
 * <p>Which file's key counts is {@link VariantKeys.Keys}'s to say, as in a city. City styles' skin rules,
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

    /**
     * Roll a multibuilding's turn, before its footprint is read. A unit beside a highway gets
     * none. Rolled by the area and not by the unit's corner, because the footprint decides
     * where the corner can be.
     */
    public static int roll(MultiBuilding mb, long seed, int ax, int az) {
        Placing p = PLACING.get();
        if (p == null || p.highway || !Config.variants()) {
            return 0;
        }
        // By its own name: a file that asks for a turned copy, x.r90, gets that turn and not x's roll on top.
        p.quarters = VariantKeys.Keys.of(VariantData.scattered(p.scattered), VariantData.multi(mb.getId().toString()),
                VariantKeys.Asset.NONE).rotations().pick(VariantKeys.roll(seed, Variants.UNIT_ROT, ax, az));
        return p.quarters;
    }

    /** The turn rolled for the multibuilding being planned, now that its spot is chosen. */
    public static Transform placed() {
        Placing p = PLACING.get();
        PLACING.remove();
        return Variants.transform(p == null ? 0 : p.quarters);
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

    /** A unit's chunk being laid on this thread, and what its support columns are laid with. */
    private static final class Laying {
        private final Unit unit;
        @Nullable
        private GenContext support;

        private Laying(Unit unit) {
            this.unit = unit;
        }
    }

    /** The plan looked up for the chunk this thread is on. */
    private static final ThreadLocal<ScatteredPlanAccessor> PLAN = new ThreadLocal<>();
    private static final ThreadLocal<Laying> LAYING = new ThreadLocal<>();
    /** Set where {@link #at} asks which unit stands on a chunk, so it is named and not laid. */
    private static final ThreadLocal<Unit[]> ASKING = new ThreadLocal<>();

    /** Lost Cities has looked up the plan of a chunk's area, which may hold no unit, or none on this chunk. */
    public static void planned(Object plan) {
        PLAN.set((ScatteredPlanAccessor) plan);
    }

    /**
     * A chunk of the planned unit is about to be laid. {@link #end} follows where this gives a unit.
     *
     * @return how to lay it, or null where it was only asked about
     */
    @Nullable
    public static Unit begin(BuildingInfo info, Building building, ScatteredSettings settings) {
        Unit unit = unit(PLAN.get(), info, building, settings.getAreasize());
        Unit[] asked = ASKING.get();
        if (asked != null) {
            asked[0] = unit;
            return null;
        }
        LAYING.set(new Laying(unit));
        return unit;
    }

    public static void end() {
        LAYING.remove();
    }

    /** What a part of the unit being laid is laid with, or null where Lost Cities lays it alone. */
    @Nullable
    public static GenContext context(IBuildingPart part) {
        return LAYING.get().unit.context(part);
    }

    /** As {@link #context}, for the part whose lowest slice the columns under the unit repeat. */
    @Nullable
    public static GenContext supportContext(IBuildingPart part) {
        Laying laying = LAYING.get();
        laying.support = laying.unit.context(part);
        return laying.support;
    }

    /** What the columns being laid are laid with, or null where Lost Cities lays them alone. */
    @Nullable
    public static GenContext support() {
        return LAYING.get().support;
    }

    /**
     * Whether a column has reached the bottom of the world without meeting ground. Lost
     * Cities stops there only because the block it just placed is not air, which a skin can
     * make it, and it would then read outside the chunk and lose it.
     */
    public static boolean belowWorld(ChunkDriver driver) {
        Laying laying = LAYING.get();
        return laying.support != null
                && driver.getY() < laying.unit.info.provider.getWorld().getMinBuildHeight();
    }

    private static Unit unit(ScatteredPlanAccessor plan, BuildingInfo info, Building building, int areasize) {
        ScatteredBuilding file = plan.lostcitiesdevtool$scattered();
        String scattered = file.getId().toString();
        String buildingId = building.getId().toString();
        MultiBuilding mb = plan.lostcitiesdevtool$multiBuilding();
        String multiId = mb == null ? null : Variants.multiId(mb);
        boolean highway = plan.lostcitiesdevtool$highwayHeight() != null;
        int quarters = Variants.quarters(plan.lostcitiesdevtool$transform());
        int ox = plan.lostcitiesdevtool$tlChunkX();
        int oz = plan.lostcitiesdevtool$tlChunkZ();
        if (!Config.variants()) {
            return new Unit(info, scattered, buildingId, multiId, highway, plan.lostcitiesdevtool$transform(),
                    GenContext.Instance.plain(quarters, ox, oz));
        }
        // A file may name a turned copy, x.r90. Its grid is turned already and its parts are not.
        Variants.Turned copy = Variants.turnedOf(mb);
        if (copy != null) {
            quarters = (quarters + copy.quarters()) % 4;
        }
        long seed = info.provider.getSeed();
        VariantKeys.Scattered own = VariantData.scattered(scattered);
        VariantKeys.Asset multi = multiId == null ? null : VariantData.multi(multiId);
        VariantKeys.Keys keys = VariantKeys.Keys.of(own, multi, VariantData.building(buildingId));
        if (mb == null && !highway) {
            // A single building is drawn after its spot, so its turn joins the plan here: one
            // chunk has no footprint to turn. The area is counted as generateScattered counts it.
            quarters = keys.rotations().pick(VariantKeys.roll(seed, Variants.UNIT_ROT,
                    (info.coord.chunkX() + 2000000) / areasize, (info.coord.chunkZ() + 2000000) / areasize));
        }
        // A unit Lost Cities turned to its road is turned whole where any file of it has a key on,
        // asked of the unit and not of this chunk, so its chunks and floors are all turned alike.
        // With none it is left exactly as Lost Cities has it: stairs and doors.
        boolean whole = quarters != 0 && (!highway || copy != null || own.lays() || multi != null && multi.lays()
                || buildingsLay(mb, buildingId)
                || file.getSupportpart() != null && VariantData.part(Variants.qualify(file.getSupportpart())).lays());
        VariantKeys.Worn worn = VariantKeys.wear(VariantKeys.roll(seed, Variants.UNIT_SKIN, ox, oz), keys.skins());
        return new Unit(info, scattered, buildingId, multiId, highway, Variants.transform(quarters),
                GenContext.Instance.of(quarters, whole, ox, oz, keys, worn, List.of(), new String[0]));
    }

    private static boolean buildingsLay(@Nullable MultiBuilding mb, String building) {
        if (mb == null) {
            return VariantData.lays(building);
        }
        for (int x = 0; x < mb.getDimX(); x++) {
            for (int z = 0; z < mb.getDimZ(); z++) {
                if (VariantData.lays(Variants.qualify(mb.getBuilding(x, z)))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The scattered unit Lost Cities stands on a chunk, or null. Asked through the same
     * call that lays one, so the answer is what generated or will. Whether a chunk can hold
     * one is asked as LostCityTerrainFeature asks it.
     *
     * <p>Scripts of other mods call this, so its name, its arguments and what {@link Unit}
     * gives are kept.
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
