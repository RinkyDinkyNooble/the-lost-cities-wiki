package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.variants.VariantData;
import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.api.ILostCityAsset;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.MultiChunk;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.CityStyle;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.RegistryAssetRegistry;
import mcjty.lostcities.worldgen.lost.regassets.data.ObjectSelector;
import net.minecraft.world.level.CommonLevelAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * Feature 5 in an area's multibuilding draw: each drawn multibuilding takes its
 * turn there, before a spot is looked for, so the spot is tested against the turned
 * footprint; and {@code "multiselection": "deck"} draws again while a group is
 * already in the area and the style still offers another.
 */
@Mixin(value = MultiChunk.class, remap = false)
public abstract class MultiChunkMixin {

    private static final String CALCULATE = "calculateBuildings(Lmcjty/lostcities/worldgen/IDimensionInfo;)"
            + "Lmcjty/lostcities/worldgen/lost/MultiChunk;";

    @Shadow
    @Final
    private ChunkCoord mc;

    @Unique
    private long lostcitiesdevtool$seed;
    @Unique
    private int lostcitiesdevtool$draws;
    @Unique
    private final Set<String> lostcitiesdevtool$drawn = new HashSet<>();

    @Inject(method = CALCULATE, at = @At("HEAD"))
    private void lostcitiesdevtool$start(IDimensionInfo provider, CallbackInfoReturnable<MultiChunk> cir) {
        lostcitiesdevtool$seed = provider.getSeed();
        lostcitiesdevtool$draws = 0;
        lostcitiesdevtool$drawn.clear();
    }

    @Redirect(method = CALCULATE, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/lost/cityassets/CityStyle;getRandomMultiBuilding("
                    + "Ljava/util/Random;Lmcjty/lostcities/varia/ChunkCoord;)Ljava/lang/String;"))
    private String lostcitiesdevtool$deck(CityStyle style, Random rand, ChunkCoord pos) {
        String name = style.getRandomMultiBuilding(rand, pos);
        if (name == null || !Config.variants()) {
            return name;
        }
        VariantKeys.Style keys = VariantData.style(style.getId().toString());
        if (keys != null && "deck".equals(keys.multiselection())) {
            Set<String> offered = new HashSet<>();
            for (ObjectSelector s : style.getMultiBuildingSelector()) {
                if (s.factor() > 0) {
                    offered.add(Variants.multiGroup(Variants.qualify(s.value())));
                }
            }
            for (int i = 0; i < 8 && lostcitiesdevtool$drawn.contains(Variants.multiGroup(Variants.qualify(name)))
                    && !lostcitiesdevtool$drawn.containsAll(offered); i++) {
                String again = style.getRandomMultiBuilding(rand, pos);
                if (again != null) {
                    name = again;
                }
            }
        }
        lostcitiesdevtool$drawn.add(Variants.multiGroup(Variants.qualify(name)));
        return name;
    }

    @Redirect(method = CALCULATE, at = @At(value = "INVOKE",
            target = "Lmcjty/lostcities/worldgen/lost/cityassets/RegistryAssetRegistry;get("
                    + "Lnet/minecraft/world/level/CommonLevelAccessor;Ljava/lang/String;)Lmcjty/lostcities/api/ILostCityAsset;"))
    private ILostCityAsset lostcitiesdevtool$turn(RegistryAssetRegistry<?, ?> registry, CommonLevelAccessor level,
                                                  String name) {
        ILostCityAsset asset = registry.get(level, name);
        if (registry == AssetRegistries.MULTI_BUILDINGS && asset instanceof MultiBuilding mb && Config.variants()) {
            int q = Variants.multiQuarters(mb, lostcitiesdevtool$seed, mc, lostcitiesdevtool$draws++);
            return Variants.turned(mb, q);
        }
        return asset;
    }
}
