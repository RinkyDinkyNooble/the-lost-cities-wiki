package com.rinkynooble.lostcitiesdevtool.verify;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** The client calls {@link ClientVerify} makes that differ by Minecraft version. */
final class VerifyCompat {

    private VerifyCompat() {
    }

    static void openCreateWorld(Minecraft mc, Screen parent) {
        CreateWorldScreen.openFresh(mc, () -> mc.setScreen(parent));
    }

    static ScreenEvent.MouseButtonPressed.Pre press(Screen screen, double x, double y, int button) {
        return new ScreenEvent.MouseButtonPressed.Pre(screen,
                new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0)), false);
    }
}
