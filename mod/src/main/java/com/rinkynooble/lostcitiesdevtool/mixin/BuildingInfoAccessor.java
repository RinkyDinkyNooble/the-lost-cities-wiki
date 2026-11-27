package com.rinkynooble.lostcitiesdevtool.mixin;

import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.StructureAvoidance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Repair 3.3's view of a plan: whether its avoidance is known, and its neighbour links. */
@Mixin(value = BuildingInfo.class, remap = false)
public interface BuildingInfoAccessor {

    @Accessor("structureAvoidance")
    StructureAvoidance.Result lostcitiesdevtool$avoidance();

    @Accessor("xmin")
    void lostcitiesdevtool$setXmin(BuildingInfo value);

    @Accessor("xmax")
    void lostcitiesdevtool$setXmax(BuildingInfo value);

    @Accessor("zmin")
    void lostcitiesdevtool$setZmin(BuildingInfo value);

    @Accessor("zmax")
    void lostcitiesdevtool$setZmax(BuildingInfo value);
}
