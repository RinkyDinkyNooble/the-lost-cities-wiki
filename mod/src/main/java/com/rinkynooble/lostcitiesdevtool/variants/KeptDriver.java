package com.rinkynooble.lostcitiesdevtool.variants;

import mcjty.lostcities.worldgen.ChunkDriver;
import net.minecraft.world.level.block.state.BlockState;

/** Lost Cities' chunk driver, able to place a state exactly as written. Added by a mixin. */
public interface KeptDriver {
    /**
     * Place a state with no connection or shape worked out, and refuse to let a
     * later neighbour reshape it, then move up one, as {@code add} does.
     */
    ChunkDriver lostcitiesdevtool$addKept(BlockState state);
}
