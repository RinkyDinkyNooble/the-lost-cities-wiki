package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.variants.GenContext;
import com.rinkynooble.lostcitiesdevtool.variants.KeptDriver;
import com.rinkynooble.lostcitiesdevtool.variants.Settle;
import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.worldgen.ChunkDriver;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.CompiledPalette;
import mcjty.lostcities.worldgen.lost.cityassets.IBuildingPart;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Feature 5. Building floors laid turned, skinned and with their connected blocks
 * kept or settled, by the DevTool's own keys.
 *
 * <p>Only the floors {@code generateBuilding} lays ({@code parts} and
 * {@code parts2}), and the parts of a scattered unit, whose context
 * {@link ScatteredMixin} sets. Streets, fronts, stairs and bridges keep Lost Cities'
 * own handling: a front faces the street whichever way the building turned.
 * A floor with no key in play gets no context, and every hook below then does
 * exactly what Lost Cities' own call would.
 */
@Mixin(value = LostCityTerrainFeature.class, remap = false)
public abstract class VariantTerrainMixin {

    private static final String GENERATE_PART = "generatePart(Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
            + "Lmcjty/lostcities/worldgen/lost/cityassets/IBuildingPart;Lmcjty/lostcities/worldgen/lost/Transform;"
            + "IIILmcjty/lostcities/worldgen/LostCityTerrainFeature$HardAirSetting;)I";

    /** Each floor of a building, laid inside its context and turned by its instance. */
    @Redirect(
            method = "generateBuilding(Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
                    + "Lmcjty/lostcities/worldgen/ChunkHeightmap;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
            at = @At(value = "INVOKE", target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;" + GENERATE_PART))
    private int lostcitiesdevtool$floor(LostCityTerrainFeature self, BuildingInfo info, IBuildingPart part,
                                        Transform transform, int ox, int oy, int oz,
                                        LostCityTerrainFeature.HardAirSetting air) {
        GenContext ctx = Config.variants() ? GenContext.of(info, part, oy) : null;
        if (ctx == null) {
            return self.generatePart(info, part, transform, ox, oy, oz, air);
        }
        GenContext previous = GenContext.CURRENT.get();
        GenContext.CURRENT.set(ctx);
        try {
            Transform t = transform == Transform.ROTATE_NONE ? Variants.transform(ctx.quarters()) : transform;
            return self.generatePart(info, part, t, ox, oy, oz, air);
        } finally {
            if (previous == null) {
                GenContext.CURRENT.remove();
            } else {
                GenContext.CURRENT.set(previous);
            }
        }
    }

    /** The palette: skins' palettes laid over Lost Cities' merge at their level. */
    @Redirect(method = GENERATE_PART,
            at = @At(value = "INVOKE", target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
                    + "computePalette(Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
                    + "Lmcjty/lostcities/worldgen/lost/cityassets/IBuildingPart;)"
                    + "Lmcjty/lostcities/worldgen/lost/cityassets/CompiledPalette;"))
    private CompiledPalette lostcitiesdevtool$palette(LostCityTerrainFeature self, BuildingInfo info,
                                                      IBuildingPart part) {
        GenContext ctx = GenContext.CURRENT.get();
        return ctx == null ? self.computePalette(info, part) : ctx.palette(part);
    }

    /** A character's block: skin maps, then city skin rules. */
    @Redirect(method = GENERATE_PART,
            at = @At(value = "INVOKE", target = "Lmcjty/lostcities/worldgen/lost/cityassets/CompiledPalette;"
                    + "get(C)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState lostcitiesdevtool$block(CompiledPalette palette, char c) {
        BlockState s = palette.get(c);
        GenContext ctx = GenContext.CURRENT.get();
        return ctx == null ? s : ctx.map(c, s);
    }

    /**
     * The turn itself. Lost Cities turns only blocks in its {@code rotatable} tag,
     * which holds stairs and doors; a building turned whole needs every state turned.
     */
    @Redirect(method = GENERATE_PART,
            at = @At(value = "INVOKE", target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
                    + "transformBlockState(Lmcjty/lostcities/worldgen/lost/Transform;"
                    + "Lnet/minecraft/world/level/block/state/BlockState;)"
                    + "Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState lostcitiesdevtool$turn(LostCityTerrainFeature self, Transform transform, BlockState b) {
        GenContext ctx = GenContext.CURRENT.get();
        return ctx == null ? self.transformBlockState(transform, b) : ctx.turn(b);
    }

    /** Placing: as Lost Cities does, as written, or queued to settle. */
    @Redirect(method = GENERATE_PART,
            at = @At(value = "INVOKE", target = "Lmcjty/lostcities/worldgen/ChunkDriver;"
                    + "add(Lnet/minecraft/world/level/block/state/BlockState;)Lmcjty/lostcities/worldgen/ChunkDriver;"))
    private ChunkDriver lostcitiesdevtool$place(ChunkDriver driver, BlockState state) {
        GenContext ctx = GenContext.CURRENT.get();
        if (ctx == null || ctx.connections == VariantKeys.Connections.LOSTCITIES) {
            return driver.add(state);
        }
        if (ctx.connections == VariantKeys.Connections.KEEP) {
            return ((KeptDriver) driver).lostcitiesdevtool$addKept(state);
        }
        if (Settle.settles(state)) {
            Settle.enqueue(ctx.level(), driver.getCurrentCopy());
        }
        return driver.add(state);
    }

    /** A command block's command, turned with its building and skinned where its skin says. */
    @Redirect(method = "handleBlockEntity(Lmcjty/lostcities/worldgen/lost/BuildingInfo;"
            + "ILnet/minecraft/world/level/WorldGenLevel;IIILnet/minecraft/world/level/block/state/BlockState;"
            + "Lmcjty/lostcities/worldgen/lost/cityassets/Palette$Info;)"
            + "Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At(value = "INVOKE", remap = true,
                    target = "Lnet/minecraft/nbt/CompoundTag;copy()Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag lostcitiesdevtool$command(CompoundTag tag) {
        CompoundTag copy = tag.copy();
        GenContext ctx = GenContext.CURRENT.get();
        if (ctx != null && copy.contains("Command", Tag.TAG_STRING)) {
            copy.putString("Command", ctx.command(copy.getString("Command")));
        }
        return copy;
    }
}
