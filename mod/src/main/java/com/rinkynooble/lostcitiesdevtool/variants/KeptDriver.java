package com.rinkynooble.lostcitiesdevtool.variants;

import net.minecraft.world.level.block.state.BlockState;

/** Lost Cities' chunk driver, able to place a state exactly as written. Added by a mixin. */
public interface KeptDriver {
    /**
     * Place a state with no connection or shape worked out, and refuse to let a
     * later neighbour reshape it. The position does not move.
     */
    void lostcitiesdevtool$keep(BlockState state);
}
