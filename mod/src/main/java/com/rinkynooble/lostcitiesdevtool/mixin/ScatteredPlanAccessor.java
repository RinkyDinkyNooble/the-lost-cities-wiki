package com.rinkynooble.lostcitiesdevtool.mixin;

import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.ScatteredBuilding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Feature 5's view of a scattered unit's plan, a private record of Lost Cities'. */
@Mixin(targets = "mcjty.lostcities.worldgen.gen.Scattered$ScatteredPlan", remap = false)
public interface ScatteredPlanAccessor {

    @Accessor("tlChunkX")
    int lostcitiesdevtool$tlChunkX();

    @Accessor("tlChunkZ")
    int lostcitiesdevtool$tlChunkZ();

    /** The road's height where the unit stands beside a highway, else null. */
    @Accessor("connectedHighwayHeight")
    Integer lostcitiesdevtool$highwayHeight();

    @Accessor("transform")
    Transform lostcitiesdevtool$transform();

    @Accessor("scattered")
    ScatteredBuilding lostcitiesdevtool$scattered();

    @Accessor("multiBuilding")
    MultiBuilding lostcitiesdevtool$multiBuilding();
}
