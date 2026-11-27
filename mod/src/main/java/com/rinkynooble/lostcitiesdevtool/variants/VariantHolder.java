package com.rinkynooble.lostcitiesdevtool.variants;

/** A chunk plan's slot for its variant view, added to Lost Cities' BuildingInfo by a mixin. */
public interface VariantHolder {
    Object lostcitiesdevtool$variant();

    void lostcitiesdevtool$setVariant(Object o);
}
