package com.rinkynooble.lostcitiesdevtool.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.rinkynooble.lostcitiesdevtool.variants.GenContext;
import com.rinkynooble.lostcitiesdevtool.variants.Scattering;
import com.rinkynooble.lostcitiesdevtool.variants.Variants;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;

/** What Lost Cities planned on a chunk, and how the DevTool's keys lay it, as JSON. */
final class ChunkPlans {

    private ChunkPlans() {
    }

    /**
     * Each chunk of a rectangle that Lost Cities planned a building or a scattered unit
     * on: the building (or the multibuilding it is part of, or the scattered file that
     * placed it), its turn and its skin. Empty outside a Lost Cities dimension. For
     * {@code look} over generated chunks.
     */
    static JsonArray over(ServerLevel level, int x0, int z0, int x1, int z1) {
        JsonArray out = new JsonArray();
        IDimensionInfo provider;
        try {
            provider = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        } catch (RuntimeException e) {
            return out;
        }
        if (provider == null || (long) (x1 - x0 + 1) * (z1 - z0 + 1) > 400) {
            return out;
        }
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                JsonObject o;
                try {
                    BuildingInfo info = BuildingInfo.getBuildingInfo(new ChunkCoord(provider.getType(), x, z), provider);
                    o = info.hasBuilding && info.buildingType != null ? city(info) : scattered(provider, info);
                } catch (RuntimeException e) {
                    // A chunk Lost Cities cannot plan. Generating it reports the fault.
                    continue;
                }
                if (o != null) {
                    o.addProperty("x", x);
                    o.addProperty("z", z);
                    out.add(o);
                }
            }
        }
        return out;
    }

    private static JsonObject city(BuildingInfo info) {
        boolean multi = partOfMulti(info);
        JsonObject o = new JsonObject();
        o.addProperty("id", Variants.placedId(multi ? info.multiBuilding : null, info.buildingType));
        if (multi) {
            o.addProperty("building", info.buildingType.getId().toString());
        }
        laid(o, GenContext.instance(info));
        return o;
    }

    @Nullable
    private static JsonObject scattered(IDimensionInfo provider, BuildingInfo info) {
        Scattering.Unit unit = Scattering.at(provider, info);
        if (unit == null) {
            return null;
        }
        JsonObject o = new JsonObject();
        o.addProperty("id", unit.scattered());
        o.addProperty("scattered", true);
        if (unit.multi() != null) {
            o.addProperty("multibuilding", unit.multi());
        }
        o.addProperty("building", unit.building());
        o.addProperty("nearhighway", unit.highway());
        laid(o, unit.instance());
        return o;
    }

    /** Whether a chunk's building is one of several of a multibuilding. */
    static boolean partOfMulti(BuildingInfo info) {
        return info.multiBuilding != null && info.multiBuildingPos.isMulti();
    }

    /** Which way an instance faces, in degrees, and which skin it wears where it wears one. */
    static void laid(JsonObject o, GenContext.Instance instance) {
        o.addProperty("rotation", instance.quarters() * 90);
        if (instance.skin() != null) {
            o.addProperty("skin", instance.skin());
        }
    }
}
