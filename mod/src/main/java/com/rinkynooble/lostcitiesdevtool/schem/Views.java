package com.rinkynooble.lostcitiesdevtool.schem;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pictures of a box of blocks: one from above and one from each side.
 *
 * <p>For a builder that cannot stand in the world. Text says exactly which block is
 * where and nothing about whether the windows line up; a picture says that at a
 * glance. Each block is one square in the colour a map would draw it, cut to the
 * block's own outline, so a slab is half a square and a pane seen edge on is a
 * line. This is a drawing of the build's shape and materials, not a render of the
 * game.
 *
 * <p><b>Every side is seen from outside, the way a person standing there sees it.</b>
 * So on the north face east is on the left, and on the south face it is on the
 * right. The top view has north at the top, which matches a layer of the text.
 *
 * <p>Nearer blocks are brighter. On a side that is distance from the viewer, and
 * from above it is height.
 *
 * <p>Lines mark what Lost Cities cuts on: every sixteenth block across, which is a
 * chunk edge and so the edge of a part, and every sixth layer up, which is where one
 * level of a building stops and the next begins.
 */
public final class Views {

    /** What a block with no map colour of its own is drawn as: glass, bars, a pane. */
    private static final int SEE_THROUGH = 0xBFE3F2;
    private static final int SKY = 0xF4F4F4;
    private static final int GROUND = 0xDADADA;
    private static final int CHUNK_LINE = 0x303030;
    private static final int LEVEL_LINE = 0xC03030;
    private static final int LABEL = 0x202020;

    /** The longest side of one view, in pixels, that the scale aims at. */
    private static final int TARGET = 960;
    private static final int GAP = 16;

    /** The five views, in the order the sheet lays them out. */
    public enum Side { NORTH, EAST, SOUTH, WEST, TOP }

    private Views() {
    }

    /**
     * Write all five views and a sheet of them into a folder.
     *
     * @return each file written, by name
     */
    public static Map<String, Path> write(BlockVolume volume, Path folder, Style style)
            throws IOException {
        Files.createDirectories(folder);
        int longest = Math.max(volume.sizeY, Math.max(volume.sizeX, volume.sizeZ));
        int scale = style.scaleFor(longest, TARGET);
        Map<Block, Integer> colours = style.colours();

        Map<String, Path> written = new LinkedHashMap<>();
        Map<Side, BufferedImage> images = new LinkedHashMap<>();
        Map<BlockState, Face[]> faces = new HashMap<>();
        for (Side side : Side.values()) {
            BufferedImage image = draw(volume, side, scale, faces, colours);
            images.put(side, image);
            Path file = folder.resolve(side.name().toLowerCase(java.util.Locale.ROOT)
                    + ".png");
            ImageIO.write(image, "png", file.toFile());
            written.put(side.name().toLowerCase(java.util.Locale.ROOT), file);
        }
        Path sheet = folder.resolve("sheet.png");
        ImageIO.write(sheet(images, scale), "png", sheet.toFile());
        written.put("sheet", sheet);
        return written;
    }

    /**
     * How the pictures are drawn, where the caller has a say.
     *
     * @param scale   pixels to a block, or 0 to fit the picture to a size that
     *                reads well
     * @param colours a caller's own colour for a block, used in place of its map
     *                colour. A map colour is what a paper map would use, and for a
     *                mod's blocks that is often nothing like the texture: grey
     *                paving drawn olive, and every piece of furniture the pale
     *                blue of a block with no map colour at all
     */
    public record Style(int scale, Map<Block, Integer> colours) {

        /** The most pixels one side of a picture may run to. */
        public static final int LONGEST = 4096;

        public static final Style DEFAULT = new Style(0, Map.of());

        int scaleFor(int blocks, int target) {
            int most = Math.max(1, LONGEST / Math.max(1, blocks));
            return scale > 0 ? Math.min(scale, most)
                    : Math.max(2, Math.min(12, target / Math.max(1, blocks)));
        }
    }

    /**
     * The layer of a level to look down from so that its ceiling is not all that
     * shows.
     *
     * <p>Lost Cities stacks levels of six, and where the next level's floor is the
     * ceiling the whole level is the room. A building drawn with its ceiling in
     * the level's own top layer shows a plan that is one flat square, reported
     * from a furnished bungalow. So from the top layer down, a layer that covers
     * more than half of what stands open in the layer under it is a lid, and the
     * plan is taken from under it.
     */
    private static int underTheLid(BlockVolume v, int from) {
        int top = Math.min(v.sizeY - 1, from + 5);
        for (int y = top; y > from; y--) {
            int open = 0;
            int covered = 0;
            for (int z = 0; z < v.sizeZ; z++) {
                for (int x = 0; x < v.sizeX; x++) {
                    if (!v.get(x, y - 1, z).isAir() || !inLevel(v, x, z, from, top)) {
                        continue;
                    }
                    open++;
                    if (!v.get(x, y, z).isAir()) {
                        covered++;
                    }
                }
            }
            if (open == 0 || covered * 2 <= open) {
                return y;
            }
        }
        // Every layer lidded the one under it: nothing to look into, so the top.
        return top;
    }

    /** Whether a column holds anything at all between two layers. */
    private static boolean inLevel(BlockVolume v, int x, int z, int from, int to) {
        for (int y = from; y <= to; y++) {
            if (!v.get(x, y, z).isAir()) {
                return true;
            }
        }
        return false;
    }

    /**
     * One level seen from above with everything over it taken away.
     *
     * @param index  the level, counted from the bottom of the box
     * @param fromY  its lowest layer
     * @param toY    the layer it is looked down from
     * @param blocks how many blocks stand in those layers
     * @param file   the picture, or null for a level that holds nothing
     */
    public record Plan(int index, int fromY, int toY, int blocks,
                       @javax.annotation.Nullable Path file) {
    }

    /**
     * Write a plan of every level of six layers, and a sheet of them all.
     *
     * <p>The five views show a building's outside and its roof, and most of what a
     * person corrects in a building is inside it: what stands in front of a
     * container, where the lights are, which floor a door stands on. A plan looks
     * down into one level from just under the next one's floor, the way a floor
     * plan is drawn.
     *
     * @param cut the layer of each level to look down from, 0 to 5, where 5 is the
     *            whole level. Below 0, each level is looked at from under its lid
     * @return each level, lowest first, and the sheet under the name {@code plans}
     *         in {@code written}
     */
    public static List<Plan> plans(BlockVolume volume, Path folder, int cut,
                                   Style style, Map<String, Path> written)
            throws IOException {
        Files.createDirectories(folder);
        int scale = style.scaleFor(Math.max(volume.sizeX, volume.sizeZ), 480);
        Map<Block, Integer> colours = style.colours();
        Map<BlockState, Face[]> faces = new HashMap<>();
        List<Plan> plans = new java.util.ArrayList<>();
        List<BufferedImage> images = new java.util.ArrayList<>();
        for (int from = 0, index = 0; from < volume.sizeY; from += 6, index++) {
            int to = cut >= 0 ? Math.min(volume.sizeY - 1, from + cut)
                    : underTheLid(volume, from);
            BlockVolume level = volume.slice(from, to);
            int blocks = level.solid();
            Path file = null;
            if (blocks > 0) {
                BufferedImage image = draw(level, Side.TOP, scale, faces, colours);
                file = folder.resolve("plan-" + index + ".png");
                ImageIO.write(image, "png", file.toFile());
                images.add(image);
            } else {
                images.add(null);
            }
            plans.add(new Plan(index, from, to, blocks, file));
        }
        // The sheet: four plans to a row, lowest level first, each numbered.
        int label = 7 * 3 + 6;
        int cellW = volume.sizeX * scale + GAP;
        int cellH = volume.sizeZ * scale + label + GAP;
        int shown = (int) images.stream().filter(java.util.Objects::nonNull).count();
        if (shown == 0) {
            return plans;
        }
        int columns = Math.min(4, shown);
        int rows = (shown + columns - 1) / columns;
        BufferedImage sheet = new BufferedImage(GAP + columns * cellW,
                GAP + rows * cellH, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < sheet.getHeight(); y++) {
            for (int x = 0; x < sheet.getWidth(); x++) {
                sheet.setRGB(x, y, 0xFFFFFF);
            }
        }
        int n = 0;
        for (int i = 0; i < images.size(); i++) {
            if (images.get(i) == null) {
                continue;
            }
            int x0 = GAP + (n % columns) * cellW;
            int y0 = GAP + (n / columns) * cellH;
            String number = String.valueOf(i);
            for (int c = 0; c < number.length(); c++) {
                letter(sheet, number.charAt(c), x0 + c * 18, y0);
            }
            paste(sheet, images.get(i), x0, y0 + label);
            n++;
        }
        Path file = folder.resolve("plans.png");
        ImageIO.write(sheet, "png", file.toFile());
        written.put("plans", file);
        return plans;
    }

    /**
     * How one block looks from one side: for each pixel of its square, how far
     * into the block the first surface is, from 0 at the near face to 1 at the far
     * one, or -1 where the block is not in the way at all.
     *
     * @param whole a full cube, which is most blocks and needs no pixels kept
     */
    private record Face(boolean whole, float[] in) {
    }

    private static final Face WHOLE = new Face(true, null);

    private static Face face(BlockState state, Side side, int scale,
                             Map<BlockState, Face[]> faces) {
        Face[] known = faces.computeIfAbsent(state, s -> new Face[Side.values().length]);
        if (known[side.ordinal()] == null) {
            known[side.ordinal()] = faceOf(state, side, scale);
        }
        return known[side.ordinal()];
    }

    /**
     * A block's outline, seen flat from one side.
     *
     * <p>A map colour says what a block is made of and nothing of its shape, so a
     * stair, a slab and a full block of one stone were three identical squares, and
     * relief is most of what a facade is. The outline is the shape the game draws
     * round a block when it is looked at.
     */
    private static Face faceOf(BlockState state, Side side, int scale) {
        List<AABB> boxes;
        try {
            boxes = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs();
        } catch (RuntimeException e) {
            // A block that asks the world for its shape. There is no world here.
            return WHOLE;
        }
        if (boxes.isEmpty()) {
            // Water, a structure void: no outline, and still worth a square.
            return WHOLE;
        }
        float[] in = new float[scale * scale];
        boolean whole = true;
        for (int py = 0; py < scale; py++) {
            for (int px = 0; px < scale; px++) {
                double u = (px + 0.5) / scale;
                double w = (py + 0.5) / scale;
                double best = -1;
                for (AABB b : boxes) {
                    boolean covers;
                    double near;
                    switch (side) {
                        case TOP -> {
                            covers = within(u, b.minX, b.maxX) && within(w, b.minZ, b.maxZ);
                            near = 1 - b.maxY;
                        }
                        case NORTH -> {
                            covers = within(1 - u, b.minX, b.maxX)
                                    && within(1 - w, b.minY, b.maxY);
                            near = b.minZ;
                        }
                        case SOUTH -> {
                            covers = within(u, b.minX, b.maxX)
                                    && within(1 - w, b.minY, b.maxY);
                            near = 1 - b.maxZ;
                        }
                        case WEST -> {
                            covers = within(u, b.minZ, b.maxZ)
                                    && within(1 - w, b.minY, b.maxY);
                            near = b.minX;
                        }
                        default -> {
                            covers = within(1 - u, b.minZ, b.maxZ)
                                    && within(1 - w, b.minY, b.maxY);
                            near = 1 - b.maxX;
                        }
                    }
                    near = Math.max(0, Math.min(1, near));
                    if (covers && (best < 0 || near < best)) {
                        best = near;
                    }
                }
                in[py * scale + px] = (float) best;
                whole &= best >= 0 && best < 1e-6;
            }
        }
        return whole ? WHOLE : new Face(false, in);
    }

    private static boolean within(double at, double from, double to) {
        return from <= at && at < to;
    }

    /** The block {@code d} deep on the line of sight through one square of a view. */
    private static BlockState at(BlockVolume v, Side side, int col, int row, int d) {
        return switch (side) {
            case TOP -> v.get(col, v.sizeY - 1 - d, row);
            case NORTH -> v.get(v.sizeX - 1 - col, v.sizeY - 1 - row, d);
            case SOUTH -> v.get(col, v.sizeY - 1 - row, v.sizeZ - 1 - d);
            case WEST -> v.get(d, v.sizeY - 1 - row, col);
            case EAST -> v.get(v.sizeX - 1 - d, v.sizeY - 1 - row, v.sizeZ - 1 - col);
        };
    }

    /**
     * How bright a surface is drawn: dimmer the further back its block stands, and
     * dimmer again the deeper it sits in its own block, which is what tells a
     * stair's tread from its riser.
     */
    private static double near(int d, double in, int depth) {
        return (1.0 - 0.5 * d / Math.max(1, depth - 1)) * (1.0 - 0.3 * in);
    }

    /** One view, {@code scale} pixels to a block. */
    static BufferedImage draw(BlockVolume v, Side side, int scale,
                              Map<BlockState, Face[]> faces,
                              Map<Block, Integer> colours) {
        boolean top = side == Side.TOP;
        int across = top || side == Side.NORTH || side == Side.SOUTH ? v.sizeX : v.sizeZ;
        int down = top ? v.sizeZ : v.sizeY;
        int depth = top ? v.sizeY : side == Side.NORTH || side == Side.SOUTH
                ? v.sizeZ : v.sizeX;
        BufferedImage image = new BufferedImage(across * scale, down * scale,
                BufferedImage.TYPE_INT_RGB);

        int behind = top ? GROUND : SKY;
        for (int row = 0; row < down; row++) {
            for (int col = 0; col < across; col++) {
                int d = 0;
                BlockState first = null;
                while (d < depth && (first = at(v, side, col, row, d)).isAir()) {
                    d++;
                }
                // Nothing on the line of sight, or a whole block first: one colour
                // for the square, which is every square of most buildings.
                Face face = d == depth ? WHOLE : face(first, side, scale, faces);
                if (face.whole()) {
                    int colour = d == depth ? behind
                            : shade(colourOf(first, colours), near(d, 0, depth));
                    for (int py = 0; py < scale; py++) {
                        for (int px = 0; px < scale; px++) {
                            image.setRGB(col * scale + px, row * scale + py, colour);
                        }
                    }
                    continue;
                }
                // A stair, a slab, a pane: each pixel of the square looks past
                // whatever does not fill it, to the first thing that does.
                for (int py = 0; py < scale; py++) {
                    for (int px = 0; px < scale; px++) {
                        int colour = behind;
                        for (int e = d; e < depth; e++) {
                            BlockState state = at(v, side, col, row, e);
                            if (state.isAir()) {
                                continue;
                            }
                            Face f = face(state, side, scale, faces);
                            float in = f.whole() ? 0 : f.in()[py * scale + px];
                            if (in < 0) {
                                continue;
                            }
                            colour = shade(colourOf(state, colours), near(e, in, depth));
                            break;
                        }
                        image.setRGB(col * scale + px, row * scale + py, colour);
                    }
                }
            }
        }

        // Chunk edges, across every view, counted from the box's west or north
        // edge as the viewer sees it mirrored or not.
        for (int col = 16; col < across; col += 16) {
            boolean mirrored = side == Side.NORTH || side == Side.EAST;
            int at = (mirrored ? across - col : col) * scale;
            for (int py = 0; py < image.getHeight(); py++) {
                blend(image, at, py, CHUNK_LINE);
            }
        }
        if (top) {
            for (int row = 16; row < down; row += 16) {
                for (int px = 0; px < image.getWidth(); px++) {
                    blend(image, px, row * scale, CHUNK_LINE);
                }
            }
        } else {
            for (int level = 6; level < down; level += 6) {
                int at = (down - level) * scale;
                for (int px = 0; px < image.getWidth(); px++) {
                    blend(image, px, at, LEVEL_LINE);
                }
            }
        }
        return image;
    }

    /** The four sides in a row and the top view under them, each with its letter. */
    private static BufferedImage sheet(Map<Side, BufferedImage> images, int scale) {
        int width = GAP;
        int tallest = 0;
        for (Side side : new Side[] {Side.NORTH, Side.EAST, Side.SOUTH, Side.WEST}) {
            width += images.get(side).getWidth() + GAP;
            tallest = Math.max(tallest, images.get(side).getHeight());
        }
        BufferedImage top = images.get(Side.TOP);
        width = Math.max(width, top.getWidth() + 2 * GAP);
        int label = 7 * 3 + 6;
        int height = GAP + label + tallest + GAP + label + top.getHeight() + GAP;
        BufferedImage sheet = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                sheet.setRGB(x, y, 0xFFFFFF);
            }
        }
        int x = GAP;
        for (Side side : new Side[] {Side.NORTH, Side.EAST, Side.SOUTH, Side.WEST}) {
            BufferedImage image = images.get(side);
            letter(sheet, side.name().charAt(0), x, GAP);
            paste(sheet, image, x, GAP + label + tallest - image.getHeight());
            x += image.getWidth() + GAP;
        }
        int below = GAP + label + tallest + GAP;
        letter(sheet, 'T', GAP, below);
        paste(sheet, top, GAP, below + label);
        return sheet;
    }

    private static void paste(BufferedImage onto, BufferedImage image, int x0, int y0) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                onto.setRGB(x0 + x, y0 + y, image.getRGB(x, y));
            }
        }
    }

    /** The letters and digits a sheet uses, as five by seven dots: no font is asked of the machine. */
    private static final Map<Character, String[]> GLYPHS = Map.ofEntries(
            Map.entry('N', new String[] {"#...#", "##..#", "#.#.#", "#.#.#", "#..##", "#...#", "#...#"}),
            Map.entry('E', new String[] {"#####", "#....", "#....", "####.", "#....", "#....", "#####"}),
            Map.entry('S', new String[] {".####", "#....", "#....", ".###.", "....#", "....#", "####."}),
            Map.entry('W', new String[] {"#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", "##.##", "#...#"}),
            Map.entry('T', new String[] {"#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."}),
            Map.entry('0', new String[] {".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."}),
            Map.entry('1', new String[] {"..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."}),
            Map.entry('2', new String[] {".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"}),
            Map.entry('3', new String[] {"####.", "....#", "....#", ".###.", "....#", "....#", "####."}),
            Map.entry('4', new String[] {"...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."}),
            Map.entry('5', new String[] {"#####", "#....", "####.", "....#", "....#", "#...#", ".###."}),
            Map.entry('6', new String[] {".###.", "#....", "#....", "####.", "#...#", "#...#", ".###."}),
            Map.entry('7', new String[] {"#####", "....#", "...#.", "..#..", "..#..", "..#..", "..#.."}),
            Map.entry('8', new String[] {".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."}),
            Map.entry('9', new String[] {".###.", "#...#", "#...#", ".####", "....#", "....#", ".###."}));

    private static void letter(BufferedImage onto, char c, int x0, int y0) {
        String[] rows = GLYPHS.get(c);
        for (int row = 0; row < rows.length; row++) {
            for (int col = 0; col < rows[row].length(); col++) {
                if (rows[row].charAt(col) != '#') {
                    continue;
                }
                for (int py = 0; py < 3; py++) {
                    for (int px = 0; px < 3; px++) {
                        onto.setRGB(x0 + col * 3 + px, y0 + row * 3 + py, LABEL);
                    }
                }
            }
        }
    }

    /** The colour a map draws a block in, or a pale blue for one a map leaves out. */
    static int colourOf(BlockState state, Map<Block, Integer> colours) {
        Integer own = colours.get(state.getBlock());
        if (own != null) {
            return own;
        }
        MapColor colour = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return colour == MapColor.NONE ? SEE_THROUGH : colour.col;
    }

    private static int shade(int rgb, double by) {
        int r = (int) (((rgb >> 16) & 0xFF) * by);
        int g = (int) (((rgb >> 8) & 0xFF) * by);
        int b = (int) ((rgb & 0xFF) * by);
        return (r << 16) | (g << 8) | b;
    }

    private static void blend(BufferedImage image, int x, int y, int rgb) {
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            return;
        }
        int under = image.getRGB(x, y);
        int r = (((under >> 16) & 0xFF) + ((rgb >> 16) & 0xFF)) / 2;
        int g = (((under >> 8) & 0xFF) + ((rgb >> 8) & 0xFF)) / 2;
        int b = ((under & 0xFF) + (rgb & 0xFF)) / 2;
        image.setRGB(x, y, (r << 16) | (g << 8) | b);
    }
}
