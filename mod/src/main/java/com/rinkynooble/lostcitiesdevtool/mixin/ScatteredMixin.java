package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.variants.GenContext;
import com.rinkynooble.lostcitiesdevtool.variants.KeptDriver;
import com.rinkynooble.lostcitiesdevtool.variants.Scattering;
import com.rinkynooble.lostcitiesdevtool.variants.Settle;
import mcjty.lostcities.worldgen.ChunkDriver;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import mcjty.lostcities.worldgen.gen.Scattered;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.Building;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.ScatteredBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredReference;
import mcjty.lostcities.worldgen.lost.regassets.data.ScatteredSettings;
import net.minecraft.world.level.block.state.BlockState;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Random;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/**
 * Feature 5 on scattered units: turned, skinned and connected by the DevTool's own
 * keys. What each hook decides is in {@link Scattering}.
 *
 * <p>With no key in play every hook here does exactly what Lost Cities' own call would.
 */
@Mixin(value = Scattered.class, remap = false)
public abstract class ScatteredMixin {

    private static final String PLAN = "calculatePlan(Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
            + "Lmcjty/lostcities/worldgen/lost/regassets/data/ScatteredSettings;II)"
            + "Lmcjty/lostcities/worldgen/gen/Scattered$ScatteredPlan;";
    private static final String GENERATE = "generateScattered(Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
            + "Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
            + "Lmcjty/lostcities/worldgen/lost/regassets/data/ScatteredSettings;)V";
    private static final String LAY = "generateScatteredBuilding(Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
            + "Lmcjty/lostcities/worldgen/lost/BuildingInfo;Lmcjty/lostcities/worldgen/lost/cityassets/Building;"
            + "Ljava/util/Random;ILmcjty/lostcities/worldgen/lost/cityassets/ScatteredBuilding$TerrainFix;"
            + "Ljava/lang/String;Lmcjty/lostcities/worldgen/lost/Transform;)V";

    /** The plan of the chunk being laid, from its lookup to its building. */
    @Unique
    private static final ThreadLocal<Object> lostcitiesdevtool$plan = new ThreadLocal<>();

    @Shadow
    private static void generateScatteredBuilding(LostCityTerrainFeature feature, BuildingInfo info, Building building,
                                                  Random rand, int lowestLevel,
                                                  ScatteredBuilding.TerrainFix terrainFix,
                                                  String supportPartName, Transform transform) {
        throw new AssertionError();
    }

    // -- planning: a multibuilding's footprint turns before its spot is drawn --------

    /** The first read of the chosen entry's name: whether it stands by a highway is known from here. */
    @Redirect(method = PLAN, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lmcjty/lostcities/worldgen/lost/regassets/data/ScatteredReference;getName()Ljava/lang/String;"))
    private static String lostcitiesdevtool$chosen(ScatteredReference reference) {
        Scattering.placing(reference);
        return reference.getName();
    }

    @Redirect(method = PLAN, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/lost/cityassets/MultiBuilding;getDimX()I"))
    private static int lostcitiesdevtool$width(MultiBuilding mb, LostCityTerrainFeature feature,
                                               ScatteredSettings settings, int ax, int az) {
        int q = Scattering.roll(mb, feature.provider.getSeed(), ax, az);
        return VariantKeys.turnedDimX(q, mb.getDimX(), mb.getDimZ());
    }

    @Redirect(method = PLAN, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/lost/cityassets/MultiBuilding;getDimZ()I"))
    private static int lostcitiesdevtool$depth(MultiBuilding mb, LostCityTerrainFeature feature,
                                               ScatteredSettings settings, int ax, int az) {
        int q = Scattering.roll(mb, feature.provider.getSeed(), ax, az);
        return VariantKeys.turnedDimX(q, mb.getDimZ(), mb.getDimX());
    }

    /** The only facing Lost Cities gives a unit away from a highway. */
    @Redirect(method = PLAN, at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
            target = "Lmcjty/lostcities/worldgen/lost/Transform;ROTATE_NONE:Lmcjty/lostcities/worldgen/lost/Transform;"))
    private static Transform lostcitiesdevtool$facing() {
        return Scattering.placed();
    }

    // -- laying ----------------------------------------------------------------------

    @Redirect(method = GENERATE, at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/ConcurrentMap;computeIfAbsent(Ljava/lang/Object;"
                    + "Ljava/util/function/Function;)Ljava/lang/Object;"))
    private static Object lostcitiesdevtool$planned(ConcurrentMap<Object, Object> plans, Object key,
                                                    Function<Object, Object> calculate) {
        Object plan = plans.computeIfAbsent(key, calculate);
        lostcitiesdevtool$plan.set(plan);
        return plan;
    }

    @Redirect(method = GENERATE, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/gen/Scattered;" + LAY))
    private static void lostcitiesdevtool$lay(LostCityTerrainFeature feature, BuildingInfo info, Building building,
                                              Random rand, int lowestLevel, ScatteredBuilding.TerrainFix terrainFix,
                                              String supportPartName, Transform transform,
                                              LostCityTerrainFeature sameFeature, BuildingInfo sameInfo,
                                              ScatteredSettings settings) {
        Object plan = lostcitiesdevtool$plan.get();
        lostcitiesdevtool$plan.remove();
        Scattering.Laying laying = Scattering.laying(plan, info, building, settings);
        if (laying == null) {
            return;
        }
        Scattering.LAYING.set(laying);
        try {
            generateScatteredBuilding(feature, info, building, rand, lowestLevel, terrainFix, supportPartName,
                    laying.unit.transform());
        } finally {
            Scattering.LAYING.remove();
        }
    }

    /** Each floor and its second part. The transform is the unit's already. */
    @Redirect(method = LAY, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;generatePart("
                    + "Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
                    + "Lmcjty/lostcities/worldgen/lost/cityassets/IBuildingPart;Lmcjty/lostcities/worldgen/lost/Transform;"
                    + "IIILmcjty/lostcities/worldgen/LostCityTerrainFeature$HardAirSetting;)I"))
    private static int lostcitiesdevtool$part(LostCityTerrainFeature feature, BuildingInfo info, IBuildingPart part,
                                              Transform transform, int ox, int oy, int oz,
                                              LostCityTerrainFeature.HardAirSetting air) {
        GenContext ctx = Scattering.LAYING.get().unit.context(part);
        if (ctx == null) {
            return feature.generatePart(info, part, transform, ox, oy, oz, air);
        }
        GenContext.CURRENT.set(ctx);
        try {
            return feature.generatePart(info, part, transform, ox, oy, oz, air);
        } finally {
            GenContext.CURRENT.remove();
        }
    }

    // -- the columns under a unit (terrainfix: repeatslice) ---------------------------

    @Redirect(method = LAY, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;computePalette("
                    + "Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
                    + "Lmcjty/lostcities/worldgen/lost/cityassets/IBuildingPart;)"
                    + "Lmcjty/lostcities/worldgen/lost/cityassets/CompiledPalette;"))
    private static CompiledPalette lostcitiesdevtool$supportPalette(LostCityTerrainFeature feature, BuildingInfo info,
                                                                    IBuildingPart part) {
        Scattering.Laying laying = Scattering.LAYING.get();
        laying.support = laying.unit.context(part);
        return laying.support == null ? feature.computePalette(info, part) : laying.support.palette(part);
    }

    /** Lost Cities turns where a column stands and not its blocks. */
    @Redirect(method = LAY, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/lost/cityassets/CompiledPalette;"
                    + "get(C)Lnet/minecraft/world/level/block/state/BlockState;"))
    private static BlockState lostcitiesdevtool$supportBlock(CompiledPalette palette, char c) {
        BlockState s = palette.get(c);
        GenContext ctx = Scattering.LAYING.get().support;
        return ctx == null || s == null ? s : ctx.turn(ctx.map(c, s));
    }

    @Redirect(method = LAY, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/ChunkDriver;"
                    + "block(Lnet/minecraft/world/level/block/state/BlockState;)Lmcjty/lostcities/worldgen/ChunkDriver;"))
    private static ChunkDriver lostcitiesdevtool$supportPlace(ChunkDriver driver, BlockState state) {
        GenContext ctx = Scattering.LAYING.get().support;
        if (ctx == null || ctx.connections == VariantKeys.Connections.LOSTCITIES || state == null) {
            return driver.block(state);
        }
        if (ctx.connections == VariantKeys.Connections.KEEP) {
            // It moves up one, as a part is laid, and a column is laid downwards.
            ((KeptDriver) driver).lostcitiesdevtool$addKept(state);
            driver.decY();
            return driver;
        }
        if (Settle.settles(state)) {
            Settle.enqueue(ctx.level(), driver.getCurrentCopy());
        }
        return driver.block(state);
    }
}
