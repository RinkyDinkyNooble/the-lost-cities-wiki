package com.rinkynooble.lostcitiesdevtool.platform;

import com.rinkynooble.lostcitiesdevtool.json5.Json5Listener;
import com.rinkynooble.lostcitiesdevtool.validate.ValidationListener;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * Hooks the asset check and the JSON5 override check onto datapack loading, which
 * happens on world load and on every {@code /reload}.
 *
 * <p>Lost Cities does not re-read its own assets on {@code /reload}, so the check
 * running there reports the files on disk rather than the ones in play. That is still
 * the useful direction: it tells an author whether the edit they just made is sound,
 * before they restart to pick it up.
 */
public final class ReloadEvents {

    private ReloadEvents() {
    }

    @SubscribeEvent
    public static void onAddReloadListener(AddServerReloadListenersEvent event) {
        event.addListener(id("validation"), new ValidationListener());
        event.addListener(id("json5"), new Json5Listener());
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(LostCitiesDevTool.MOD_ID, path);
    }
}
