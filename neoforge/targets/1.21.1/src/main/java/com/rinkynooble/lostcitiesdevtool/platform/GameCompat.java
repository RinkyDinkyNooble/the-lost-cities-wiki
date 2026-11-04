package com.rinkynooble.lostcitiesdevtool.platform;

import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The game calls that differ between the Minecraft versions this source builds for.
 * Each target has its own copy of this class with the same methods, so the shared
 * source says what it wants and never which version it is on.
 *
 * <p>This copy is Minecraft 1.21 and 1.21.1.
 */
public final class GameCompat {

    /** Vanilla's gamemaster level, the level {@code /tp} and {@code /give} ask for. */
    private static final int GAMEMASTER = 2;

    private GameCompat() {
    }

    public static boolean isOp(CommandSourceStack source) {
        return source.hasPermission(GAMEMASTER);
    }

    public static boolean isOp(ServerPlayer player) {
        return player.hasPermissions(GAMEMASTER);
    }

    public static ResourceLocation id(ResourceKey<?> key) {
        return key.location();
    }

    public static HoverEvent hoverText(Component text) {
        return new HoverEvent(HoverEvent.Action.SHOW_TEXT, text);
    }

    public static ClickEvent runCommand(String command) {
        return new ClickEvent(ClickEvent.Action.RUN_COMMAND, command);
    }

    public static ClickEvent suggestCommand(String command) {
        return new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command);
    }

    public static ClickEvent copyToClipboard(String text) {
        return new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text);
    }

    public static HolderLookup<Block> blockLookup() {
        return BuiltInRegistries.BLOCK.asLookup();
    }

    public static <R> Registry<R> registry(ServerLevel level, ResourceKey<Registry<R>> key) {
        return level.registryAccess().registryOrThrow(key);
    }

    /** The first y no block can occupy. */
    public static int maxBuildHeight(LevelHeightAccessor level) {
        return level.getMaxBuildHeight();
    }

    public static void teleport(ServerPlayer player, ServerLevel level,
                                double x, double y, double z, float yaw, float pitch) {
        player.teleportTo(level, x, y, z, yaw, pitch);
    }

    public static BlockPos spawnPos(ServerLevel level) {
        return level.getSharedSpawnPos();
    }

    public static String tagString(CompoundTag tag, String key) {
        return tag.getString(key);
    }

    public static double tagDouble(CompoundTag tag, String key) {
        return tag.getDouble(key);
    }

    public static float tagFloat(CompoundTag tag, String key) {
        return tag.getFloat(key);
    }

    public static CompoundTag tagCompound(CompoundTag tag, String key) {
        return tag.getCompound(key);
    }

    public static void writePackFormat(JsonObject pack) {
        pack.addProperty("pack_format",
                SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA));
    }

    public static CompoundTag saveBlockEntity(BlockEntity entity, HolderLookup.Provider registries) {
        return entity.saveWithoutMetadata(registries);
    }

    public static void loadBlockEntity(BlockEntity entity, CompoundTag tag, HolderLookup.Provider registries) {
        entity.loadWithComponents(tag, registries);
    }
}
