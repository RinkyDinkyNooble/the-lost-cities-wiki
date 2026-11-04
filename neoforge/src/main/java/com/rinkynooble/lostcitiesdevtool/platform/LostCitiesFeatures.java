package com.rinkynooble.lostcitiesdevtool.platform;

/**
 * What this Lost Cities has, for code that behaves differently without it. Asked of its
 * classes rather than worked out from its version, as {@link MixinPlugin} does.
 */
public final class LostCitiesFeatures {

    private static final String BUILDING = "mcjty.lostcities.worldgen.lost.regassets.BuildingRE";

    /** Lost Cities 8.3.0 and later: a building's floor bounds can replace the profile's. */
    private static final boolean OVERRIDE_FLOORS = hasField(BUILDING, "overrideFloors");

    private LostCitiesFeatures() {
    }

    public static boolean overrideFloors() {
        return OVERRIDE_FLOORS;
    }

    private static boolean hasField(String className, String field) {
        try {
            Class.forName(className, false, LostCitiesFeatures.class.getClassLoader())
                    .getDeclaredField(field);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }
}
