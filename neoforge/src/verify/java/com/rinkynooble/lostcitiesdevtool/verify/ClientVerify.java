package com.rinkynooble.lostcitiesdevtool.verify;

import com.mojang.logging.LogUtils;
import com.rinkynooble.lostcitiesdevtool.client.ProfileListAccess;
import com.rinkynooble.lostcitiesdevtool.mixin.GuiLCConfigAccessor;
import mcjty.lostcities.gui.GuiLCConfig;
import mcjty.lostcities.gui.LostCitySetup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.MixinEnvironment;

import java.util.Objects;

/**
 * Drives the client-only features on a real client, then closes it. Never shipped: run
 * by {@code mod/tools/check-neoforge-client.py}, which reads the lines this logs.
 *
 * <p>A dedicated server never loads the classes these patch, so nothing else runs them.
 * The right click is posted as the event the game would post, so it goes through the
 * mod's real listener. What this cannot see is whether the screen looks right.
 */
@Mod("lostcities_devtool_verify")
public class ClientVerify {

    private static final Logger LOG = LogUtils.getLogger();
    private static final int RIGHT_BUTTON = 1;
    private static final int RIGHT_MARGIN = 100;
    private static final int WRONG_X = 5;
    private static final int SETTLE_TICKS = 5;
    private static final int FRAMES_TO_DRAW = 3;
    private static final int FRAME_TIMEOUT_TICKS = 200;

    private int step;
    private int wait;
    private int failed;
    private CreateWorldScreen createWorld;
    private Button cities;
    private GuiLCConfig config;
    private int frames;
    private int framesAtMove;
    private int ticksWaitingForFrames;

    public ClientVerify(Dist dist) {
        if (dist == Dist.CLIENT) {
            NeoForge.EVENT_BUS.register(this);
        }
    }

    private void check(String what, boolean passed, Object detail) {
        LOG.info("DEVTOOL-VERIFY {} {} [{}]", passed ? "pass" : "FAIL", what, detail);
        if (!passed) {
            failed++;
        }
    }

    /** The anchor runs per frame, and a slow first frame can hold several ticks. */
    @SubscribeEvent
    public void onFrame(ScreenEvent.Render.Post event) {
        frames++;
    }

    @SubscribeEvent
    public void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (wait > 0) {
            wait--;
            return;
        }
        try {
            run(mc);
        } catch (Exception | LinkageError e) {
            LOG.error("DEVTOOL-VERIFY FAIL step {} threw", step, e);
            failed++;
            finish(mc);
        }
    }

    private void run(Minecraft mc) {
        switch (step) {
            case 0 -> {
                // The title screen, or the accessibility screen a first launch shows instead.
                if (mc.screen == null || mc.getOverlay() != null) {
                    return;
                }
                MixinEnvironment.getCurrentEnvironment().audit();
                check("client mixins reached GuiLCConfig",
                        GuiLCConfigAccessor.class.isAssignableFrom(GuiLCConfig.class), "accessor");
                check("client mixins reached LostCitySetup",
                        ProfileListAccess.class.isAssignableFrom(LostCitySetup.class), "profile list");
                VerifyCompat.openCreateWorld(mc, mc.screen);
                step = 1;
            }
            case 1 -> {
                if (!(mc.screen instanceof CreateWorldScreen screen)) {
                    return;
                }
                createWorld = screen;
                cities = citiesButton(screen);
                check("the Cities button exists", cities != null, "CreateWorldScreen");
                if (cities == null) {
                    finish(mc);
                    return;
                }
                cities.setX(WRONG_X);
                framesAtMove = frames;
                step = 2;
            }
            case 2 -> {
                if (frames < framesAtMove + FRAMES_TO_DRAW && ticksWaitingForFrames++ < FRAME_TIMEOUT_TICKS) {
                    return;
                }
                check("frames were drawn after the move", frames > framesAtMove, frames - framesAtMove);
                int wanted = createWorld.width - RIGHT_MARGIN;
                check("anchorCitiesButton put the button back", cities.getX() == wanted,
                        "x " + cities.getX() + ", wanted " + wanted);
                config = new GuiLCConfig(createWorld);
                mc.setScreen(config);
                wait = SETTLE_TICKS;
                step = 3;
            }
            case 3 -> {
                Button profile = ((GuiLCConfigAccessor) config).lostcitiesdevtool$profileButton();
                check("the profile button exists", profile != null, "GuiLCConfig");
                if (profile == null) {
                    finish(mc);
                    return;
                }
                LostCitySetup setup = config.getLocalSetup();
                String before = setup.getProfile();
                double x = profile.getX() + 1.0;
                double y = profile.getY() + 1.0;
                ScreenEvent.MouseButtonPressed.Pre click =
                        VerifyCompat.press(config, x, y, RIGHT_BUTTON);
                NeoForge.EVENT_BUS.post(click);
                check("right click cycled the profile back", !Objects.equals(before, setup.getProfile()),
                        before + " to " + setup.getProfile());
                check("right click was consumed", click.isCanceled(), "cancelled");

                ScreenEvent.MouseButtonPressed.Pre elsewhere =
                        VerifyCompat.press(config, profile.getX() - 50.0, y, RIGHT_BUTTON);
                String same = setup.getProfile();
                NeoForge.EVENT_BUS.post(elsewhere);
                check("a right click elsewhere did nothing",
                        Objects.equals(same, setup.getProfile()) && !elsewhere.isCanceled(), same);
                step = 4;
            }
            case 4 -> {
                // Lost Cities builds this list only when its screen asks, so a fresh setup
                // with a profile chosen is the state the crash needs. The list being null
                // first is what makes this test the repair and not the normal path.
                LostCitySetup fresh = new LostCitySetup(() -> {
                });
                fresh.setProfile("default");
                ProfileListAccess list = (ProfileListAccess) (Object) fresh;
                check("the fixture starts with no profile list", list.lostcitiesdevtool$profiles() == null,
                        "null before customize");
                fresh.customize();
                check("fixCustomizeCrash: customize ran on it and the list was rebuilt",
                        list.lostcitiesdevtool$profiles() != null, list.lostcitiesdevtool$profiles());
                finish(mc);
            }
            default -> {
            }
        }
    }

    private void finish(Minecraft mc) {
        LOG.info("DEVTOOL-VERIFY done, {} failed", failed);
        step = -1;
        mc.stop();
    }

    private static Button citiesButton(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button button && "Cities".equals(button.getMessage().getString())) {
                return button;
            }
        }
        return null;
    }
}
