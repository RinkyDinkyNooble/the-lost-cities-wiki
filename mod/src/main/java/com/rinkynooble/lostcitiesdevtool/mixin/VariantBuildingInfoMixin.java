package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.variants.VariantHolder;
import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.api.ILostCityBuilding;
import mcjty.lostcities.api.LostChunkCharacteristics;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import mcjty.lostcities.api.LostCityEvent;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Feature 5 on the chunk plan: a turned multibuilding's anchor, the one-chunk
 * re-pick of {@code "selection": "norepeat"}, the plan's variant slot, and repair
 * 3.3 (neighbour links that keep provisional plans alive).
 */
@Mixin(value = BuildingInfo.class, remap = false)
public abstract class VariantBuildingInfoMixin implements VariantHolder {

    @Unique
    private volatile Object lostcitiesdevtool$variant;

    @Override
    public Object lostcitiesdevtool$variant() {
        return lostcitiesdevtool$variant;
    }

    @Override
    public void lostcitiesdevtool$setVariant(Object o) {
        lostcitiesdevtool$variant = o;
    }

    /**
     * A turned multibuilding's floors, cellars and building palette come from its
     * authored (0, 0) building, as an unturned one's do. These are the reads of the
     * plan's own building that decide them; the floor parts themselves still come
     * from each chunk's own building.
     */
    @Redirect(method = {"getMaxcellars", "getMinfloors", "getMaxfloors", "getCompiledPalette",
            "<init>(Lmcjty/lostcities/varia/ChunkCoord;Lmcjty/lostcities/worldgen/IDimensionInfo;)V"},
            at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
                    target = "Lmcjty/lostcities/worldgen/lost/BuildingInfo;buildingType:"
                            + "Lmcjty/lostcities/api/ILostCityBuilding;"))
    private ILostCityBuilding lostcitiesdevtool$anchor(BuildingInfo self) {
        if (self.multiBuilding != null && Config.variants()) {
            ILostCityBuilding a = Variants.anchor(self);
            if (a != null) {
                return a;
            }
        }
        return self.buildingType;
    }

    /**
     * {@code "selection": "norepeat"}: Lost Cities has picked the chunk's building;
     * before its plan is published to the event and the cache, pick again where a
     * neighbour holds the same group.
     */
    @Redirect(method = {
            // 7.5.6 plans a chunk at a time; 7.5.1 to 7.5.5 compute under a dimension lock.
            // One of the two is in each version, and the event is posted once in it.
            "computeChunkCharacteristics(Lmcjty/lostcities/varia/ChunkCoord;"
                    + "Lmcjty/lostcities/worldgen/IDimensionInfo;)Lmcjty/lostcities/worldgen/plan/Staged;",
            "getChunkCharacteristicsLocked(Lmcjty/lostcities/varia/ChunkCoord;"
                    + "Lmcjty/lostcities/worldgen/IDimensionInfo;)Lmcjty/lostcities/api/LostChunkCharacteristics;"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/eventbus/api/IEventBus;post(Lnet/minecraftforge/eventbus/api/Event;)Z"))
    private static boolean lostcitiesdevtool$norepeat(IEventBus bus, Event event, ChunkCoord coord,
                                                      IDimensionInfo provider) {
        if (Config.variants() && event instanceof LostCityEvent.CharacteristicsEvent ce) {
            LostChunkCharacteristics c = ce.getCharacteristics();
            Variants.norepeat(c, coord, provider);
        }
        return bus.post(event);
    }

    // -- repair 3.3 -------------------------------------------------------------

    @Redirect(method = "getXmin", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lmcjty/lostcities/worldgen/lost/BuildingInfo;xmin:Lmcjty/lostcities/worldgen/lost/BuildingInfo;"))
    private void lostcitiesdevtool$xmin(BuildingInfo self, BuildingInfo value) {
        if (lostcitiesdevtool$keep(value)) {
            ((BuildingInfoAccessor) self).lostcitiesdevtool$setXmin(value);
        }
    }

    @Redirect(method = "getXmax", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lmcjty/lostcities/worldgen/lost/BuildingInfo;xmax:Lmcjty/lostcities/worldgen/lost/BuildingInfo;"))
    private void lostcitiesdevtool$xmax(BuildingInfo self, BuildingInfo value) {
        if (lostcitiesdevtool$keep(value)) {
            ((BuildingInfoAccessor) self).lostcitiesdevtool$setXmax(value);
        }
    }

    @Redirect(method = "getZmin", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lmcjty/lostcities/worldgen/lost/BuildingInfo;zmin:Lmcjty/lostcities/worldgen/lost/BuildingInfo;"))
    private void lostcitiesdevtool$zmin(BuildingInfo self, BuildingInfo value) {
        if (lostcitiesdevtool$keep(value)) {
            ((BuildingInfoAccessor) self).lostcitiesdevtool$setZmin(value);
        }
    }

    @Redirect(method = "getZmax", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lmcjty/lostcities/worldgen/lost/BuildingInfo;zmax:Lmcjty/lostcities/worldgen/lost/BuildingInfo;"))
    private void lostcitiesdevtool$zmax(BuildingInfo self, BuildingInfo value) {
        if (lostcitiesdevtool$keep(value)) {
            ((BuildingInfoAccessor) self).lostcitiesdevtool$setZmax(value);
        }
    }

    /**
     * Keep a neighbour link unless the repair is on and the neighbour's plan is
     * provisional. A provisional plan is not cached, so the next call asks the
     * planner again, which returns the cached plan once there is one.
     */
    @Unique
    private static boolean lostcitiesdevtool$keep(BuildingInfo value) {
        return value == null || !Config.fixNeighbourLeak()
                || ((BuildingInfoAccessor) value).lostcitiesdevtool$avoidance().isKnown();
    }
}
