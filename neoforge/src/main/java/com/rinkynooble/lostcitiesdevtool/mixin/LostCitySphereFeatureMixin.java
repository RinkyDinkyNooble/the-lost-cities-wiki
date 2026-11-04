package com.rinkynooble.lostcitiesdevtool.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import mcjty.lostcities.worldgen.LostCitySphereFeature;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Feature 1.1. Gives the sphere feature the catch the terrain feature already has.
 *
 * <p>{@code LostCityFeature} wraps its call to {@code LostCityTerrainFeature.generate}
 * in a {@code catch (Exception)}, which is what makes a mistake in a datapack
 * survivable: the chunk fails, a line is logged, and generation moves on.
 *
 * <p>{@code LostCitySphereFeature} contains no {@code try} anywhere in the class. It
 * reaches {@code BuildingInfo} through {@code Spheres.generateSpheres} and
 * {@code ChunkFixer.generateVines}, and building that info is what evaluates a
 * building's part conditions. So the same fault escapes to vanilla's feature placer
 * and becomes a {@code ReportedException: Feature placement}.
 *
 * <p>The sphere feature only does this work on {@code landscapeType} spheres,
 * cavernspheres or space, which is why the difference goes unnoticed on a default
 * profile.
 *
 * <p>Measured on Lost Cities 7.4.12 with one building whose levels were not fully
 * covered: {@code default} gave 35 caught faults and none escaping, {@code spheres}
 * gave 18 caught and 21 escaping, and the dedicated server shut down.
 *
 * <p>Redirecting the {@code generateSpheres} call rather than wrapping the whole
 * method is deliberate. It puts the guard around exactly the work the terrain
 * feature guards, and leaves {@code getDimensionInfo} unguarded in both features, so
 * a profile pointing at a missing world style still fails loudly rather than being
 * silently swallowed here.
 *
 * <p>This changes nothing about what generates. A chunk that would have failed still
 * fails, and is left in the same partial state. It changes only whether the failure
 * takes the server with it.
 */
@Mixin(LostCitySphereFeature.class)
public abstract class LostCitySphereFeatureMixin {

    /**
     * Where the sphere call lives depends on the version: directly in {@code place} up
     * to 8.3.10 and 9.4.2, and from 8.4.0 and 9.5.0 in the lambda the chunk locking
     * wrapper calls. The call itself moved too: {@code generateSpheres} is a method of
     * the terrain feature up to 8.2.2 and static on {@code Spheres} from 8.2.3.
     *
     * <p>Seen from a wrapper those two calls take the same three things, a receiver
     * being the first argument, and calling on through {@code Operation} names neither
     * class. Naming {@code Spheres} here would stop this class linking on 8.2.2.
     */
    @WrapOperation(
            method = {"place(Lnet/minecraft/world/level/levelgen/feature/FeaturePlaceContext;)Z",
                    "lambda$place$0(Lnet/minecraft/server/level/WorldGenRegion;"
                            + "Lnet/minecraft/world/level/WorldGenLevel;"
                            + "Lmcjty/lostcities/worldgen/IDimensionInfo;)Z"},
            at = {@At(value = "INVOKE",
                    target = "Lmcjty/lostcities/worldgen/gen/Spheres;generateSpheres("
                            + "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;"
                            + "Lnet/minecraft/server/level/WorldGenRegion;"
                            + "Lnet/minecraft/world/level/chunk/ChunkAccess;)V"),
                    @At(value = "INVOKE",
                            target = "Lmcjty/lostcities/worldgen/LostCityTerrainFeature;generateSpheres("
                                    + "Lnet/minecraft/server/level/WorldGenRegion;"
                                    + "Lnet/minecraft/world/level/chunk/ChunkAccess;)V")})
    private static void lostcitiesdevtool$guardSphereGeneration(
            LostCityTerrainFeature feature, WorldGenRegion region, ChunkAccess chunk,
            Operation<Void> original) {

        if (!Config.catchSphereFeatureErrors()) {
            original.call(feature, region, chunk);
            return;
        }

        try {
            original.call(feature, region, chunk);
        } catch (Exception e) {
            // Same shape as the message LostCityFeature logs, with 'sphere' added so
            // the two paths can be told apart in a log.
            LostCitiesDevTool.LOGGER.error("Error generating sphere chunk {},{}: {}",
                    chunk.getPos().x, chunk.getPos().z, e.getMessage());
            e.printStackTrace();
        }
    }
}
