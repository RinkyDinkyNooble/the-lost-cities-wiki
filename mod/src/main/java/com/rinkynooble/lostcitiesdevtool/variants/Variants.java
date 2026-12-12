package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.core.VariantKeys;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import mcjty.lostcities.api.ILostCityBuilding;
import mcjty.lostcities.api.ILostCityMultiBuilding;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.regassets.MultiBuildingRE;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.CommonLevelAccessor;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the DevTool's keys meet Lost Cities' generation: which way an instance
 * faces, which skin it wears, which group it counts as, and the turned copies of
 * multibuildings Lost Cities places as if they were its own.
 *
 * <p>Every roll is a hash of the world seed and the instance's position, so a
 * chunk generates the same way whichever order chunks are generated in and however
 * often its plan is thrown away and made again.
 */
public final class Variants {

    // Salts, one per kind of roll, so two rolls on one chunk are independent.
    static final long ROT = 0x524F5441L;
    static final long MBROT = 0x4D42524FL;
    static final long SKIN = 0x534B494EL;
    static final long PART_SKIN = 0x50534B4EL;
    static final long RULE = 0x52554C45L;
    static final long REPEAT = 0x52455045L;
    static final long UNIT_ROT = 0x55524F54L;
    static final long UNIT_SKIN = 0x55534B4EL;

    private Variants() {
    }

    /** A Lost Cities name as an id: a name with no namespace is Lost Cities' own. */
    public static String qualify(String name) {
        return com.rinkynooble.lostcitiesdevtool.core.CrossChecks.qualify(name);
    }

    /** On a datapack load: the compiled block maps and rules. */
    static void clearCaches() {
        States.clear();
        Skins.clear();
    }

    /**
     * Before a server loads its levels, and after it stops: the turned copies, built
     * from the last world's multibuildings. When Lost Cities empties its own caches,
     * so no plan outlives the copies it names. Not on a {@code /reload}, because Lost
     * Cities keeps planned chunks that still point at them.
     */
    public static void clearTurned() {
        BY_NAME.clear();
    }

    // ------------------------------------------------------------------ turned multibuildings

    /** A turned multibuilding: the id it was turned from, by how much, and its authored (0, 0). */
    public record Turned(ResourceLocation base, int quarters, String anchor) {
    }

    private static final Pattern SUFFIX = Pattern.compile("^(.*)\\.r(90|180|270)$");
    private static final Map<String, MultiBuilding> BY_NAME = new ConcurrentHashMap<>();

    /** The id a turned copy's name would be a copy of, or null for any other name. */
    @Nullable
    static String copyOf(String id) {
        Matcher m = SUFFIX.matcher(id);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * The multibuilding turned {@code quarters} times. Its name is the base's with
     * {@code .r90}, {@code .r180} or {@code .r270}, which is what Lost Cities stores
     * and later looks up again; the lookup comes back here.
     */
    public static MultiBuilding turned(MultiBuilding base, int quarters) {
        int q = Math.floorMod(quarters, 4);
        if (q == 0) {
            return base;
        }
        ResourceLocation id = base.getId();
        String key = id + ".r" + VariantKeys.DEGREES[q];
        return BY_NAME.computeIfAbsent(key, k -> {
            java.util.List<java.util.List<String>> grid = new java.util.ArrayList<>();
            for (int x = 0; x < base.getDimX(); x++) {
                java.util.List<String> row = new java.util.ArrayList<>();
                for (int z = 0; z < base.getDimZ(); z++) {
                    row.add(base.getBuilding(x, z));
                }
                grid.add(row);
            }
            MultiBuildingRE re = new MultiBuildingRE(
                    VariantKeys.turnedSize(q, base.getDimX(), base.getDimZ()),
                    VariantKeys.turnedSize(q, base.getDimZ(), base.getDimX()),
                    VariantKeys.turnGrid(q, grid, base.getDimX(), base.getDimZ()));
            re.setRegistryName(new ResourceLocation(id.getNamespace(),
                    id.getPath() + ".r" + VariantKeys.DEGREES[q]));
            return new MultiBuilding(re);
        });
    }

    /**
     * What a placed multibuilding was turned from, or null where it was not turned.
     *
     * <p>Read from its name and its own grid, never from which object it is: Lost
     * Cities keeps plans and areas holding a turned copy across the points where the
     * copies are made again, so two objects of one name must answer alike. The name
     * decides because the registry hook gives every {@code .r90}, {@code .r180} and
     * {@code .r270} name to a turned copy, but for a file of that name with nothing to be
     * a copy of.
     */
    @Nullable
    public static Turned turnedOf(@Nullable ILostCityMultiBuilding mb) {
        if (mb == null) {
            return null;
        }
        ResourceLocation id = mb.getId();
        Matcher m = id == null ? null : SUFFIX.matcher(id.getPath());
        if (m == null || !m.matches() || VariantData.named(id.toString())) {
            return null;
        }
        int q = Integer.parseInt(m.group(2)) / 90;
        // The authored grid's size, and where its (0, 0) went.
        int dimX = VariantKeys.turnedSize(q, mb.getDimX(), mb.getDimZ());
        int dimZ = VariantKeys.turnedSize(q, mb.getDimZ(), mb.getDimX());
        int[] at = VariantKeys.turnCell(q, 0, 0, dimX, dimZ);
        return new Turned(new ResourceLocation(id.getNamespace(), m.group(1)), q, mb.getBuilding(at[0], at[1]));
    }

    /** The authored id of a multibuilding, turned or not. */
    public static String multiId(ILostCityMultiBuilding mb) {
        Turned t = turnedOf(mb);
        return (t == null ? mb.getId() : t.base()).toString();
    }

    /**
     * For the registry hook: a turned name resolved to its turned copy, or null where the
     * name is a file's own. A file named {@code x.r90} is its own where there is no
     * {@code x} to turn, and with the variants switched off.
     */
    @Nullable
    public static MultiBuilding resolve(CommonLevelAccessor level, ResourceLocation name) {
        Matcher m = SUFFIX.matcher(name.getPath());
        if (!m.matches() || VariantData.named(name.toString())) {
            return null;
        }
        MultiBuilding cached = BY_NAME.get(name.toString());
        if (!com.rinkynooble.lostcitiesdevtool.platform.Config.variants()) {
            // Only a copy a plan already holds, where they were switched off in a running server.
            return declared(level, CustomRegistries.MULTIBUILDINGS_REGISTRY_KEY, name) ? null : cached;
        }
        if (cached != null) {
            return cached;
        }
        // A name that is neither a file nor a copy is Lost Cities' to report.
        ResourceLocation base = new ResourceLocation(name.getNamespace(), m.group(1));
        if (!declared(level, CustomRegistries.MULTIBUILDINGS_REGISTRY_KEY, base)) {
            return null;
        }
        return turned(AssetRegistries.MULTI_BUILDINGS.get(level, base), Integer.parseInt(m.group(2)) / 90);
    }

    /**
     * Whether a pack has an asset. Asked before Lost Cities' own lookup, which throws for
     * one that is not there and so fails the chunk being laid.
     */
    static boolean declared(CommonLevelAccessor level, ResourceKey<? extends Registry<?>> kind, ResourceLocation id) {
        return level.registryAccess().registry(kind).map(r -> r.containsKey(id)).orElse(false);
    }

    // ------------------------------------------------------------------ facing

    /** The quarter turns of the building on a chunk: its multibuilding's, or its own roll. */
    public static int quarters(BuildingInfo info) {
        if (!com.rinkynooble.lostcitiesdevtool.platform.Config.variants()) {
            return 0;
        }
        if (info.multiBuilding != null) {
            Turned t = turnedOf(info.multiBuilding);
            return t == null ? 0 : t.quarters();
        }
        if (info.buildingType == null) {
            return 0;
        }
        return VariantData.building(info.buildingType.getId().toString()).rotations().pick(VariantKeys.roll(
                info.provider.getSeed(), ROT, info.coord.chunkX(), info.coord.chunkZ()));
    }

    /** A multibuilding's quarter turns for one draw in an area. */
    public static int multiQuarters(MultiBuilding mb, long seed, ChunkCoord area, int draw) {
        return VariantData.multi(mb.getId().toString()).rotations().pick(VariantKeys.roll(
                seed, MBROT, area.chunkX(), area.chunkZ(), draw));
    }

    /** The quarter turns of one of Lost Cities' rotations. */
    public static int quarters(Transform t) {
        return switch (t) {
            case ROTATE_90 -> 1;
            case ROTATE_180 -> 2;
            case ROTATE_270 -> 3;
            default -> 0;
        };
    }

    public static Transform transform(int quarters) {
        return switch (Math.floorMod(quarters, 4)) {
            case 1 -> Transform.ROTATE_90;
            case 2 -> Transform.ROTATE_180;
            case 3 -> Transform.ROTATE_270;
            default -> Transform.ROTATE_NONE;
        };
    }

    /**
     * The building a turned multibuilding's floors and palette come from: its
     * authored (0, 0). Unturned, Lost Cities takes them from the world top-left
     * chunk, which is the authored (0, 0); turned, the world top-left is another
     * building, whose floor limits and palette would differ.
     */
    @Nullable
    public static ILostCityBuilding anchor(BuildingInfo info) {
        Turned t = turnedOf(info.multiBuilding);
        if (t == null) {
            return null;
        }
        return AssetRegistries.BUILDINGS.get(info.provider.getWorld(), t.anchor());
    }

    // ------------------------------------------------------------------ groups

    /** The group a building counts as for selection: its `group` key, else its id. */
    public static String buildingGroup(String id) {
        String group = VariantData.building(id).group();
        return group != null ? group : id;
    }

    public static String multiGroup(String id) {
        String group = VariantData.multi(id).group();
        return group != null ? group : id;
    }

    /** The id a placed building is known by: its multibuilding's, or its own where {@code mb} is null. */
    public static String placedId(@Nullable ILostCityMultiBuilding mb, ILostCityBuilding building) {
        return mb != null ? multiId(mb) : building.getId().toString();
    }

    /** The group a placed building counts as: its multibuilding's, or its own where {@code mb} is null. */
    public static String placedGroup(@Nullable ILostCityMultiBuilding mb, ILostCityBuilding building) {
        return mb != null ? multiGroup(multiId(mb)) : buildingGroup(building.getId().toString());
    }

    /** The group a planned chunk's building belongs to, or null where it has none. */
    @Nullable
    public static String group(mcjty.lostcities.api.LostChunkCharacteristics c) {
        if (c == null || !c.isCity || !c.couldHaveBuilding) {
            return null;
        }
        return c.multiBuilding == null && c.buildingType == null ? null : placedGroup(c.multiBuilding, c.buildingType);
    }

    // ------------------------------------------------------------------ norepeat

    /**
     * Pick again for a one-chunk building whose neighbour holds the same group.
     *
     * <p>Only chunks whose x + z is odd pick again, and only against their four
     * neighbours, which all have an even x + z and so never pick again. Each answer
     * therefore depends on Lost Cities' own picks one chunk away and no further: no
     * chain across a city, no cycle, no dependence on which chunk was asked first.
     * Even chunks may still match each other diagonally.
     */
    public static void norepeat(mcjty.lostcities.api.LostChunkCharacteristics c, ChunkCoord coord,
                                IDimensionInfo provider) {
        if (!c.isCity || !c.couldHaveBuilding || c.multiPos == null || !c.multiPos.isSingle()
                || c.buildingType == null || !(c.cityStyle instanceof mcjty.lostcities.worldgen.lost.cityassets.CityStyle style)) {
            return;
        }
        if (((coord.chunkX() + coord.chunkZ()) & 1) == 0) {
            return;
        }
        VariantKeys.Style keys = VariantData.style(style.getId().toString());
        if (keys == null || !"norepeat".equals(keys.selection())) {
            return;
        }
        var world = provider.getWorld();
        if (mcjty.lostcities.worldgen.lost.City.getPredefinedBuildingAtTopLeft(world, coord) != null) {
            return;
        }
        Set<String> taken = new java.util.HashSet<>();
        for (ChunkCoord n : new ChunkCoord[]{coord.west(), coord.east(), coord.north(), coord.south()}) {
            String g = group(BuildingInfo.getChunkCharacteristics(n, provider));
            if (g != null) {
                taken.add(g);
            }
        }
        String mine = buildingGroup(c.buildingType.getId().toString());
        if (!taken.contains(mine)) {
            return;
        }
        for (int attempt = 0; attempt < 8; attempt++) {
            java.util.Random r = new java.util.Random(VariantKeys.mix(provider.getSeed(), REPEAT,
                    coord.chunkX(), coord.chunkZ(), attempt));
            String name = style.getRandomBuilding(r, coord);
            if (name == null) {
                continue;
            }
            ILostCityBuilding b = AssetRegistries.BUILDINGS.get(world, name);
            if (b == null) {
                continue;
            }
            if (!taken.contains(buildingGroup(b.getId().toString()))) {
                c.buildingType = b;
                c.buildingTypeId = b.getId();
                return;
            }
        }
        // Every attempt matched a neighbour: the style offers too little to avoid it.
    }

    static void warnOnce(String key, String message) {
        if (WARNED.add(key)) {
            LostCitiesDevTool.LOGGER.warn(message);
        }
    }

    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
}
