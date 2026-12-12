package com.rinkynooble.lostcitiesdevtool.variants;

import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The variants' server-side hooks: the settle queue's tick and persistence, and cache lifetimes. */
@Mod.EventBusSubscriber(modid = LostCitiesDevTool.MOD_ID)
public final class VariantEvents {

    private VariantEvents() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            Settle.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onChunkSave(ChunkDataEvent.Save event) {
        if (event.getLevel() instanceof Level level && !level.isClientSide()) {
            Settle.save(level, event.getChunk(), event.getData());
        }
    }

    @SubscribeEvent
    public static void onChunkRead(ChunkDataEvent.Load event) {
        if (event.getLevel() instanceof Level level && !level.isClientSide()) {
            Settle.load(level, event.getChunk(), event.getData());
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getChunk() instanceof LevelChunk chunk && !chunk.getLevel().isClientSide()) {
            Settle.loaded(chunk.getLevel(), chunk.getPos());
        }
    }

    /**
     * A reload binds its block tags after its listeners have run, so a chunk laid between
     * the two can have compiled a map against the old ones.
     */
    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        Variants.clearCaches();
    }

    /**
     * Before the levels load, as Lost Cities empties its caches. At
     * {@code ServerStartingEvent} the spawn area is already planned and laid.
     */
    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        Variants.clearTurned();
        Settle.clear();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        Variants.clearTurned();
        Settle.clear();
    }
}
