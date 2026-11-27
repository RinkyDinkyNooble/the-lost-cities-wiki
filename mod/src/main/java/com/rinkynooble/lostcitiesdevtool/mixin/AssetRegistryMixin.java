package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.api.ILostCityAsset;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.RegistryAssetRegistry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.CommonLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feature 5. A turned multibuilding's name ({@code id.r90}, {@code .r180},
 * {@code .r270}) found again by Lost Cities' own lookups, which a planned chunk
 * makes by the name its area stored.
 */
@Mixin(value = RegistryAssetRegistry.class, remap = false)
public abstract class AssetRegistryMixin {

    @Inject(method = "get(Lnet/minecraft/world/level/CommonLevelAccessor;Lnet/minecraft/resources/ResourceLocation;)"
            + "Lmcjty/lostcities/api/ILostCityAsset;", at = @At("HEAD"), cancellable = true)
    private void lostcitiesdevtool$turned(CommonLevelAccessor level, ResourceLocation name,
                                          CallbackInfoReturnable<ILostCityAsset> cir) {
        if (name != null && (Object) this == AssetRegistries.MULTI_BUILDINGS && name.getPath().contains(".r")) {
            MultiBuilding t = Variants.resolve(level, name);
            if (t != null) {
                cir.setReturnValue(t);
            }
        }
    }
}
