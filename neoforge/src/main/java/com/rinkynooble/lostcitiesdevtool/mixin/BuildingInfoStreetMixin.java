package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.platform.Config;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo.StreetType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Repair 3.2. Makes the {@code full} street shape reachable.
 *
 * <p>Apart from {@link BuildingInfoMixin} because the two have different histories:
 * Lost Cities 8.0.0 to 8.2.6 roll the street type with {@code nextInt(int)} and have no
 * bug to repair, so {@code MixinPlugin} skips this one there and keeps the other.
 */
@Mixin(BuildingInfo.class)
public abstract class BuildingInfoStreetMixin {

    /**
     * The bound that reaches FULL, worked out once.
     *
     * <p>It cannot change at runtime, and {@code Enum.values()} clones its backing
     * array on every call. This is read per street chunk.
     */
    private static final int FULL_STREET_BOUND = StreetType.values().length - 1;

    /**
     * The street type is chosen with
     * {@code StreetType.values()[random.nextInt(0, values().length - 2)]}. The bound
     * of {@code nextInt(origin, bound)} is exclusive, and the enum holds NORMAL,
     * FULL and PARK, so the expression is {@code nextInt(0, 1)} and only NORMAL can
     * ever come out. PARK is set by its own branch above, so the subtraction was
     * meant to exclude it, and excludes FULL as well by being one too large.
     *
     * <p>This changes what generates. Street layouts gain a shape they have never
     * had, which is the point, and a city style that leaves {@code streetblocks.parts.full}
     * undefined will start using whatever it inherits for that shape.
     *
     * <p>There is exactly one {@code nextInt(int, int)} call in this class, so no
     * slice is needed to identify it.
     */
    @ModifyArg(
            method = "<init>(Lmcjty/lostcities/varia/ChunkCoord;"
                    + "Lmcjty/lostcities/worldgen/IDimensionInfo;)V",
            at = @At(value = "INVOKE",
                    target = "Ljava/util/Random;nextInt(II)I"),
            index = 1)
    private int lostcitiesdevtool$reachFullStreet(int bound) {
        if (!Config.fixFullStreetShape()) {
            return bound;
        }
        // Restore the one the subtraction removed, and keep PARK excluded.
        return FULL_STREET_BOUND;
    }
}
