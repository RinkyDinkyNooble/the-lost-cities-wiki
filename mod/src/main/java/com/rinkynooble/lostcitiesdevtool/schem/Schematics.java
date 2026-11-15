package com.rinkynooble.lostcitiesdevtool.schem;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.rinkynooble.lostcitiesdevtool.core.Building;
import com.rinkynooble.lostcitiesdevtool.core.Json;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Reading a building out of a file, and writing one into a file.
 *
 * <p>Three formats in, chosen by the file's extension:
 *
 * <ul>
 *   <li>{@code .schem}, the Sponge schematic WorldEdit and most build sites write,
 *       versions 1 to 3.</li>
 *   <li>{@code .nbt}, what a vanilla structure block saves.</li>
 *   <li>{@code .json}, the text building of {@link Building}.</li>
 * </ul>
 *
 * <p>Read here and not through WorldEdit. A schematic is compressed NBT and the
 * game already reads NBT and block names, so this needs nothing installed, and the
 * WorldEdit that exists for this game version stops at version 2 of the format.
 *
 * <p><b>A block this game does not have is counted, never quietly air.</b> A
 * schematic built with another mod, or saved by a newer game, names blocks that are
 * not here, and a paste with holes where they were looks like a paste that worked.
 */
public final class Schematics {

    /**
     * What a file held.
     *
     * @param format   what it was read as, for telling the caller
     * @param unknown  each block name this game does not have, with its cell count
     * @param entities how many entities the file carried. None are kept: a part of
     *                 a Lost Cities building has nowhere to put one
     */
    public record Loaded(BlockVolume volume, String format,
                         Map<String, Integer> unknown, int entities) {
    }

    private Schematics() {
    }

    public static Loaded read(Path file, HolderLookup<Block> blocks) throws IOException {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".json")) {
            return readText(file, blocks);
        }
        CompoundTag root;
        try (InputStream in = Files.newInputStream(file)) {
            root = NbtIo.readCompressed(in);
        } catch (IOException | RuntimeException e) {
            throw new IOException("not compressed NBT, which a .schem and a .nbt "
                    + "both are: " + e.getMessage());
        }
        if (name.endsWith(".nbt")) {
            return readStructure(root, blocks);
        }
        return readSponge(root, blocks);
    }

    // ---------------------------------------------------------------------- text

    private static Loaded readText(Path file, HolderLookup<Block> blocks)
            throws IOException {
        Building building;
        try {
            building = Building.parse(JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (Building.Malformed e) {
            throw new IOException(e.getMessage());
        } catch (JsonParseException | IllegalStateException e) {
            throw new IOException("not valid JSON: " + e.getMessage());
        }
        checkSize(building.sizeX, building.sizeY, building.sizeZ);
        Map<String, Integer> unknown = new LinkedHashMap<>();
        return new Loaded(BlockVolume.of(building, blocks, unknown), "text building",
                unknown, 0);
    }

    public static void writeText(Path file, BlockVolume volume) throws IOException {
        writeText(file, volume, null);
    }

    /**
     * The box as a text building, with what a reader would otherwise have to dig
     * out of text: each block entity's data as an object beside the text of it,
     * its loot table by name, and the notes left on the box.
     *
     * <p>The {@code nbt} text is what {@code schem place} reads back, and stays.
     * {@code tag} and {@code lootTable} are for a program asking "does this
     * container hold that table", which against the text was a search for a
     * substring.
     */
    public static void writeText(Path file, BlockVolume volume,
                                 @Nullable com.google.gson.JsonArray notes)
            throws IOException {
        com.google.gson.JsonObject doc = volume.toBuilding().toJson();
        for (Map.Entry<String, com.google.gson.JsonElement> e
                : doc.getAsJsonObject("palette").entrySet()) {
            if (!e.getValue().isJsonObject()
                    || !e.getValue().getAsJsonObject().has("nbt")) {
                continue;
            }
            com.google.gson.JsonObject entry = e.getValue().getAsJsonObject();
            try {
                CompoundTag tag = net.minecraft.nbt.TagParser.parseTag(
                        entry.get("nbt").getAsString());
                entry.add("tag", net.minecraft.nbt.NbtOps.INSTANCE.convertTo(
                        com.mojang.serialization.JsonOps.INSTANCE, tag));
                String loot = Diff.lootTable(tag);
                if (loot != null) {
                    entry.addProperty("lootTable", loot);
                }
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException
                     | RuntimeException ex) {
                // The text is still there, and is what a paste reads.
            }
        }
        if (notes != null && !notes.isEmpty()) {
            doc.add("notes", notes);
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, Json.PRETTY.toJson(doc) + "\n", StandardCharsets.UTF_8);
    }

    // -------------------------------------------------------------------- sponge

    /**
     * A Sponge schematic, any of its three versions.
     *
     * <p>Versions 1 and 2 keep the blocks at the root and version 3 moves them
     * under {@code Blocks} and the whole file under {@code Schematic}. A cell's
     * index is {@code x + z * Width + y * Width * Length}, and the block data is one
     * variable-length integer a cell.
     */
    private static Loaded readSponge(CompoundTag root, HolderLookup<Block> blocks)
            throws IOException {
        if (root.contains("Schematic", Tag.TAG_COMPOUND)) {
            root = root.getCompound("Schematic");
        }
        if (!root.contains("Width") || !root.contains("Height")
                || !root.contains("Length")) {
            throw new IOException("no Width, Height and Length, so this is not a "
                    + "Sponge schematic. An older .schematic file is a different "
                    + "format this does not read");
        }
        int sizeX = root.getShort("Width") & 0xFFFF;
        int sizeY = root.getShort("Height") & 0xFFFF;
        int sizeZ = root.getShort("Length") & 0xFFFF;
        checkSize(sizeX, sizeY, sizeZ);

        CompoundTag holder = root.contains("Blocks", Tag.TAG_COMPOUND)
                ? root.getCompound("Blocks") : root;
        CompoundTag names = holder.getCompound("Palette");
        byte[] data = holder.contains("Data") ? holder.getByteArray("Data")
                : holder.getByteArray("BlockData");
        ListTag entities = holder.contains("BlockEntities")
                ? holder.getList("BlockEntities", Tag.TAG_COMPOUND)
                : holder.getList("TileEntities", Tag.TAG_COMPOUND);

        int most = 0;
        for (String key : names.getAllKeys()) {
            most = Math.max(most, names.getInt(key));
        }
        BlockState[] states = new BlockState[most + 1];
        String[] written = new String[most + 1];
        for (String key : names.getAllKeys()) {
            int id = names.getInt(key);
            written[id] = key;
            try {
                states[id] = BlockStateParser.parseForBlock(blocks, key, false)
                        .blockState();
            } catch (CommandSyntaxException e) {
                states[id] = null;
            }
        }

        BlockVolume volume = new BlockVolume(sizeX, sizeY, sizeZ);
        Map<String, Integer> unknown = new LinkedHashMap<>();
        int cell = 0;
        int at = 0;
        int cellsWanted = sizeX * sizeY * sizeZ;
        while (at < data.length && cell < cellsWanted) {
            int id = 0;
            int shift = 0;
            while (true) {
                byte b = data[at++];
                id |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    break;
                }
                shift += 7;
                if (at >= data.length) {
                    throw new IOException("the block data ends inside a number");
                }
            }
            int x = cell % sizeX;
            int z = (cell / sizeX) % sizeZ;
            int y = cell / (sizeX * sizeZ);
            if (id >= states.length || written[id] == null) {
                throw new IOException("the block data names palette entry " + id
                        + ", which the palette does not have");
            }
            if (states[id] == null) {
                unknown.merge(written[id], 1, Integer::sum);
            } else if (!states[id].isAir()) {
                volume.set(x, y, z, states[id], null);
            }
            cell++;
        }
        if (cell < cellsWanted) {
            throw new IOException("the block data holds " + cell + " cells and the "
                    + "size asks for " + cellsWanted);
        }

        for (int i = 0; i < entities.size(); i++) {
            CompoundTag entity = entities.getCompound(i);
            int[] pos = entity.getIntArray("Pos");
            if (pos.length != 3 || pos[0] < 0 || pos[0] >= sizeX || pos[1] < 0
                    || pos[1] >= sizeY || pos[2] < 0 || pos[2] >= sizeZ) {
                continue;
            }
            CompoundTag own;
            if (entity.contains("Data", Tag.TAG_COMPOUND)) {
                own = entity.getCompound("Data").copy();
            } else {
                own = entity.copy();
                own.remove("Pos");
                own.remove("Id");
            }
            for (String key : new String[] {"x", "y", "z", "id"}) {
                own.remove(key);
            }
            BlockState state = volume.get(pos[0], pos[1], pos[2]);
            if (!state.isAir()) {
                volume.set(pos[0], pos[1], pos[2], state, own);
            }
        }
        int version = root.getInt("Version");
        return new Loaded(volume, "Sponge schematic version " + version, unknown,
                root.getList("Entities", Tag.TAG_COMPOUND).size());
    }

    /**
     * Write version 2 of the format.
     *
     * <p>The root tag is written by hand because the format names it
     * {@code Schematic}, and the game's own writer leaves the name empty.
     */
    public static void writeSponge(Path file, BlockVolume volume) throws IOException {
        CompoundTag palette = new CompoundTag();
        Map<BlockState, Integer> ids = new LinkedHashMap<>();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        ListTag entities = new ListTag();
        for (int y = 0; y < volume.sizeY; y++) {
            for (int z = 0; z < volume.sizeZ; z++) {
                for (int x = 0; x < volume.sizeX; x++) {
                    BlockState state = volume.get(x, y, z);
                    Integer id = ids.get(state);
                    if (id == null) {
                        id = ids.size();
                        ids.put(state, id);
                        palette.putInt(BlockStateParser.serialize(state), id);
                    }
                    int n = id;
                    while ((n & ~0x7F) != 0) {
                        data.write((n & 0x7F) | 0x80);
                        n >>>= 7;
                    }
                    data.write(n);
                    CompoundTag tag = volume.tagAt(x, y, z);
                    if (tag != null) {
                        CompoundTag entity = tag.copy();
                        entity.put("Pos", new IntArrayTag(new int[] {x, y, z}));
                        BlockEntityType<?> type = blockEntityType(state);
                        if (type == null) {
                            continue;
                        }
                        entity.putString("Id", String.valueOf(BuiltInRegistries
                                .BLOCK_ENTITY_TYPE.getKey(type)));
                        entities.add(entity);
                    }
                }
            }
        }
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion",
                SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) volume.sizeX);
        root.putShort("Height", (short) volume.sizeY);
        root.putShort("Length", (short) volume.sizeZ);
        root.put("Offset", new IntArrayTag(new int[] {0, 0, 0}));
        root.putInt("PaletteMax", ids.size());
        root.put("Palette", palette);
        root.putByteArray("BlockData", data.toByteArray());
        root.put("BlockEntities", entities);

        Files.createDirectories(file.getParent());
        try (OutputStream raw = Files.newOutputStream(file);
             DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeByte(Tag.TAG_COMPOUND);
            out.writeUTF("Schematic");
            root.write(out);
        }
    }

    /** The kind of block entity a block carries, or null for one that has none. */
    @Nullable
    private static BlockEntityType<?> blockEntityType(BlockState state) {
        for (BlockEntityType<?> type : BuiltInRegistries.BLOCK_ENTITY_TYPE) {
            if (type.isValid(state)) {
                return type;
            }
        }
        return null;
    }

    // ----------------------------------------------------------------- structure

    /** What a vanilla structure block saves: a size, a palette, a list of blocks. */
    private static Loaded readStructure(CompoundTag root, HolderLookup<Block> blocks)
            throws IOException {
        ListTag size = root.getList("size", Tag.TAG_INT);
        if (size.size() != 3) {
            throw new IOException("no 'size' of three numbers, so this is not a "
                    + "structure file");
        }
        int sizeX = size.getInt(0);
        int sizeY = size.getInt(1);
        int sizeZ = size.getInt(2);
        checkSize(sizeX, sizeY, sizeZ);
        ListTag palette = root.contains("palette") ? root.getList("palette",
                Tag.TAG_COMPOUND) : root.getList("palettes", Tag.TAG_LIST).getList(0);

        BlockState[] states = new BlockState[palette.size()];
        String[] written = new String[palette.size()];
        for (int i = 0; i < states.length; i++) {
            CompoundTag entry = palette.getCompound(i);
            written[i] = entry.getString("Name");
            ResourceLocation id = ResourceLocation.tryParse(written[i]);
            // Asked first, because the game's own reader answers air for a block it
            // does not have and says nothing.
            states[i] = id != null && BuiltInRegistries.BLOCK.containsKey(id)
                    ? NbtUtils.readBlockState(blocks, entry) : null;
        }

        BlockVolume volume = new BlockVolume(sizeX, sizeY, sizeZ);
        Map<String, Integer> unknown = new LinkedHashMap<>();
        ListTag list = root.getList("blocks", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag block = list.getCompound(i);
            ListTag pos = block.getList("pos", Tag.TAG_INT);
            int id = block.getInt("state");
            if (pos.size() != 3 || id < 0 || id >= states.length) {
                continue;
            }
            int x = pos.getInt(0);
            int y = pos.getInt(1);
            int z = pos.getInt(2);
            if (x < 0 || x >= sizeX || y < 0 || y >= sizeY || z < 0 || z >= sizeZ) {
                continue;
            }
            if (states[id] == null) {
                unknown.merge(written[id], 1, Integer::sum);
            } else if (!states[id].isAir()) {
                volume.set(x, y, z, states[id], block.contains("nbt", Tag.TAG_COMPOUND)
                        ? block.getCompound("nbt").copy() : null);
            }
        }
        return new Loaded(volume, "vanilla structure", unknown,
                root.getList("entities", Tag.TAG_COMPOUND).size());
    }

    private static void checkSize(int x, int y, int z) throws IOException {
        if (x <= 0 || y <= 0 || z <= 0) {
            throw new IOException("a size of " + x + " by " + y + " by " + z
                    + " holds nothing");
        }
        if (x > 160 || z > 160 || (long) x * y * z > BlockVolume.MAX_CELLS) {
            throw new IOException(x + " by " + y + " by " + z + " is larger than "
                    + "the largest plot, which is 160 by 160: ten chunks square is "
                    + "the largest multibuilding Lost Cities places");
        }
    }
}
