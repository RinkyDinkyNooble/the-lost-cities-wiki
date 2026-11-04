package com.rinkynooble.lostcitiesdevtool.platform;

import com.google.gson.JsonArray;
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
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackFormat;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.Set;

/**
 * The game calls that differ between the Minecraft versions this source builds for.
 * Each target has its own copy of this class with the same methods, so the shared
 * source says what it wants and never which version it is on.
 *
 * <p>This copy is Minecraft 1.21.11.
 */
public final class GameCompat {

    private GameCompat() {
    }

    public static boolean isOp(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean isOp(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static Identifier id(ResourceKey<?> key) {
        return key.identifier();
    }

    public static HoverEvent hoverText(Component text) {
        return new HoverEvent.ShowText(text);
    }

    public static ClickEvent runCommand(String command) {
        return new ClickEvent.RunCommand(command);
    }

    public static ClickEvent suggestCommand(String command) {
        return new ClickEvent.SuggestCommand(command);
    }

    public static ClickEvent copyToClipboard(String text) {
        return new ClickEvent.CopyToClipboard(text);
    }

    public static HolderLookup<Block> blockLookup() {
        return BuiltInRegistries.BLOCK;
    }

    public static <R> Registry<R> registry(ServerLevel level, ResourceKey<Registry<R>> key) {
        return level.registryAccess().lookupOrThrow(key);
    }

    /** The first y no block can occupy. {@code getMaxY} is the last one that can. */
    public static int maxBuildHeight(LevelHeightAccessor level) {
        return level.getMaxY() + 1;
    }

    public static void teleport(ServerPlayer player, ServerLevel level,
                                double x, double y, double z, float yaw, float pitch) {
        player.teleportTo(level, x, y, z, Set.<Relative>of(), yaw, pitch, true);
    }

    public static BlockPos spawnPos(ServerLevel level) {
        return level.getRespawnData().pos();
    }

    public static String tagString(CompoundTag tag, String key) {
        return tag.getStringOr(key, "");
    }

    public static double tagDouble(CompoundTag tag, String key) {
        return tag.getDoubleOr(key, 0.0);
    }

    public static float tagFloat(CompoundTag tag, String key) {
        return tag.getFloatOr(key, 0.0F);
    }

    public static CompoundTag tagCompound(CompoundTag tag, String key) {
        return tag.getCompoundOrEmpty(key);
    }

    /** From 1.21.9 a pack declares a range of formats, each a major and a minor. */
    public static void writePackFormat(JsonObject pack) {
        PackFormat format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
        JsonArray both = new JsonArray();
        both.add(format.major());
        both.add(format.minor());
        pack.add("min_format", both);
        pack.add("max_format", both.deepCopy());
    }

    public static CompoundTag saveBlockEntity(BlockEntity entity, HolderLookup.Provider registries) {
        return entity.saveWithoutMetadata(registries);
    }

    public static void loadBlockEntity(BlockEntity entity, CompoundTag tag, HolderLookup.Provider registries) {
        entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, tag));
    }
}
