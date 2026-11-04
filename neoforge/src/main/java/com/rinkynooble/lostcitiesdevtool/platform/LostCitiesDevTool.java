package com.rinkynooble.lostcitiesdevtool.platform;

import com.mojang.logging.LogUtils;
import com.rinkynooble.lostcitiesdevtool.core.AssetValidator;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Authoring tools for The Lost Cities.
 *
 * <p>The mod adds no content and generates nothing of its own. Features that only
 * affect diagnostics are on by default. Features that change what generates are off
 * by default, so a world made with this mod installed is reproducible without it.
 *
 * <p>Listeners are registered here rather than with {@code @EventBusSubscriber},
 * because that annotation's bus argument changes between the NeoForge versions this
 * source builds for, and this call does not.
 */
@Mod(LostCitiesDevTool.MOD_ID)
public class LostCitiesDevTool {

    public static final String MOD_ID = "lostcities_devtool";
    public static final Logger LOGGER = LogUtils.getLogger();

    public LostCitiesDevTool(IEventBus modBus, ModContainer container, Dist dist) {
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        AssetValidator.strictOptionalFields(true);
        modBus.addListener(ModEvents::onCommonSetup);
        NeoForge.EVENT_BUS.register(ServerEvents.class);
        NeoForge.EVENT_BUS.register(ReloadEvents.class);
        if (dist == Dist.CLIENT) {
            NeoForge.EVENT_BUS.register(ClientEvents.class);
        }
        LOGGER.info("The Lost Cities - DevTool loaded");
    }
}
