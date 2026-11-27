package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.variants.KeptDriver;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import mcjty.lostcities.worldgen.ChunkDriver;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.StructureVoidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feature 5, {@code "connections": "keep"}. Places a state as the palette wrote it.
 *
 * <p>Lost Cities' {@code correct()} works a pane's, bar's, fence's or wall's
 * connections and a stair's shape out against what is already laid, and every block
 * laid after it reshapes its neighbours through {@code updateAdjacent}. A kept cell
 * skips the first and refuses the second, for the rest of the chunk.
 */
@Mixin(value = ChunkDriver.class, remap = false)
public abstract class ChunkDriverMixin implements KeptDriver {

    @Shadow
    @Final
    private BlockPos.MutableBlockPos current;

    @Unique
    private final LongOpenHashSet lostcitiesdevtool$kept = new LongOpenHashSet();

    @Shadow
    private void setBlock(BlockPos p, BlockState state) {
        throw new AssertionError();
    }

    @Shadow
    private BlockState getBlockSafe(BlockPos p) {
        throw new AssertionError();
    }

    @Shadow
    public abstract void incY();

    @Override
    public ChunkDriver lostcitiesdevtool$addKept(BlockState state) {
        // Structure void keeps what was there, as correct() makes it.
        if (!(state.getBlock() instanceof StructureVoidBlock)) {
            setBlock(current, state);
            lostcitiesdevtool$kept.add(current.asLong());
        }
        incY();
        return (ChunkDriver) (Object) this;
    }

    @Inject(method = "updateAdjacent(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("HEAD"), cancellable = true)
    private void lostcitiesdevtool$refuse(BlockState state, Direction direction, BlockPos pos, ChunkAccess chunk,
                                          CallbackInfoReturnable<BlockState> cir) {
        if (!lostcitiesdevtool$kept.isEmpty() && lostcitiesdevtool$kept.contains(pos.asLong())) {
            cir.setReturnValue(getBlockSafe(pos));
        }
    }

    @Inject(method = "setPrimer(Lnet/minecraft/world/level/LevelAccessor;"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;)V", at = @At("HEAD"))
    private void lostcitiesdevtool$newChunk(LevelAccessor region, ChunkAccess primer, CallbackInfo ci) {
        lostcitiesdevtool$kept.clear();
    }
}
