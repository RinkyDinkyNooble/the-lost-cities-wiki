package com.rinkynooble.lostcitiesdevtool.platform;

import com.rinkynooble.lostcitiesdevtool.command.ExportCommand;
import com.rinkynooble.lostcitiesdevtool.command.ImportCommand;
import com.rinkynooble.lostcitiesdevtool.command.PlotCommand;
import com.rinkynooble.lostcitiesdevtool.command.ReportCommand;
import com.rinkynooble.lostcitiesdevtool.command.WorkshopCommand;
import com.rinkynooble.lostcitiesdevtool.json5.Json5Listener;
import com.rinkynooble.lostcitiesdevtool.json5.Json5Overrides;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.bus.api.SubscribeEvent;

import java.util.List;

/**
 * Commands, and the jobs that wait for a server or a player. The hook onto datapack
 * loading differs by version and is in {@code ReloadEvents}.
 */
public class ServerEvents {

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        ReportCommand.register(event.getDispatcher());
        WorkshopCommand.register(event.getDispatcher());
        PlotCommand.register(event.getDispatcher());
        PlotCommand.registerMark(event.getDispatcher());
        ExportCommand.register(event.getDispatcher());
        ImportCommand.register(event.getDispatcher());
    }

    /**
     * Read back the rows a previous import grew, before anything asks the layout
     * where a plot is.
     *
     * <p>Without this a build after a restart would lay the catalogue out at its
     * default sizes, and every plot an import added past those would be orphaned:
     * still full of blocks, no longer part of the catalogue, and invisible to the
     * export.
     */
    @SubscribeEvent
    public static void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        com.rinkynooble.lostcitiesdevtool.workshop.Workshop
                .loadGrownRows(event.getServer());
    }

    /**
     * Says once, in chat, which files are shadowed.
     *
     * <p>The log carries the same wording, but a shadowed file is the kind of fault an
     * author hits while testing rather than while reading logs, and the symptom is an
     * edit that appears to do nothing.
     *
     * <p>Operators only. On a shared server nobody else can act on it, and the profile
     * half of the list is settled before any player is in a position to change it.
     */
    @SubscribeEvent
    public static void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!Config.warnOnJson5Override()) {
            return;
        }
        List<String> overrides = Json5Overrides.all();
        if (overrides.isEmpty() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!GameCompat.isOp(player)) {
            return;
        }
        // One message per line. Sent as a single literal with newlines in it, the
        // client wrapped each entry into two or three pieces and the list stopped
        // reading as a list.
        for (Component line : Json5Listener.lines(overrides)) {
            player.sendSystemMessage(line);
        }
    }
}
