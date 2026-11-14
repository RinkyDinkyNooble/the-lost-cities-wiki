package com.rinkynooble.lostcitiesdevtool.schem;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pictures of a box of blocks: one from above and one from each side.
 *
 * <p>For a builder that cannot stand in the world. Text says exactly which block is
 * where and nothing about whether the windows line up; a picture says that at a
 * glance. Each block is one square in the colour a map would draw it, so this is a
 * drawing of the build's shape and materials, not a render of the game.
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
    public static Map<String, Path> write(BlockVolume volume, Path folder)
            throws IOException {
        Files.createDirectories(folder);
        int longest = Math.max(volume.sizeY, Math.max(volume.sizeX, volume.sizeZ));
        int scale = Math.max(2, Math.min(12, TARGET / Math.max(1, longest)));

        Map<String, Path> written = new LinkedHashMap<>();
        Map<Side, BufferedImage> images = new LinkedHashMap<>();
        for (Side side : Side.values()) {
            BufferedImage image = draw(volume, side, scale);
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

    /** One view, {@code scale} pixels to a block. */
    static BufferedImage draw(BlockVolume v, Side side, int scale) {
        boolean top = side == Side.TOP;
        int across = top || side == Side.NORTH || side == Side.SOUTH ? v.sizeX : v.sizeZ;
        int down = top ? v.sizeZ : v.sizeY;
        int depth = top ? v.sizeY : side == Side.NORTH || side == Side.SOUTH
                ? v.sizeZ : v.sizeX;
        BufferedImage image = new BufferedImage(across * scale, down * scale,
                BufferedImage.TYPE_INT_RGB);

        for (int row = 0; row < down; row++) {
            for (int col = 0; col < across; col++) {
                int colour = top ? GROUND : SKY;
                for (int d = 0; d < depth; d++) {
                    int x;
                    int y;
                    int z;
                    switch (side) {
                        case TOP -> {
                            x = col;
                            z = row;
                            y = v.sizeY - 1 - d;
                        }
                        case NORTH -> {
                            x = v.sizeX - 1 - col;
                            y = v.sizeY - 1 - row;
                            z = d;
                        }
                        case SOUTH -> {
                            x = col;
                            y = v.sizeY - 1 - row;
                            z = v.sizeZ - 1 - d;
                        }
                        case WEST -> {
                            z = col;
                            y = v.sizeY - 1 - row;
                            x = d;
                        }
                        default -> {
                            z = v.sizeZ - 1 - col;
                            y = v.sizeY - 1 - row;
                            x = v.sizeX - 1 - d;
                        }
                    }
                    BlockState state = v.get(x, y, z);
                    if (state.isAir()) {
                        continue;
                    }
                    double near = 1.0 - 0.5 * d / Math.max(1, depth - 1);
                    colour = shade(colourOf(state), near);
                    break;
                }
                for (int py = 0; py < scale; py++) {
                    for (int px = 0; px < scale; px++) {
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

    /** N, E, S, W and T as five by seven dots: no font is asked of the machine. */
    private static final Map<Character, String[]> GLYPHS = Map.of(
            'N', new String[] {"#...#", "##..#", "#.#.#", "#.#.#", "#..##", "#...#", "#...#"},
            'E', new String[] {"#####", "#....", "#....", "####.", "#....", "#....", "#####"},
            'S', new String[] {".####", "#....", "#....", ".###.", "....#", "....#", "####."},
            'W', new String[] {"#...#", "#...#", "#.#.#", "#.#.#", "#.#.#", "##.##", "#...#"},
            'T', new String[] {"#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."});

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
    static int colourOf(BlockState state) {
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
