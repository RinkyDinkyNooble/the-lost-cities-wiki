package com.rinkynooble.lostcitiesdevtool.workshop;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;

/**
 * Where this mod keeps what it writes: one folder beside each world, and one under
 * the game's {@code config} folder.
 *
 * <p>Beside the world for what belongs to one workshop: the plot registry, each
 * plot's settings, the palette ledger and the licences an import copied, so that a
 * world copied or deleted takes them with it. Under {@code config} for what outlives
 * a world: exports, and the copy a wipe takes before destroying anything.
 *
 * <p>Absolute and normalised, because each is printed for someone to click and copy.
 */
public final class Folders {

    /** The folder's name in both places. */
    public static final String NAME = "lostcitiesdevtool";

    private Folders() {
    }

    public static Path world(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(NAME)
                .toAbsolutePath().normalize();
    }

    public static Path exports() {
        return config().resolve("exports");
    }

    public static Path backups() {
        return config().resolve("backups");
    }

    /** Buildings on their way in or out: schematics, structure files, text buildings. */
    public static Path schematics() {
        return config().resolve("schematics");
    }

    /** Files of commands for {@code /lcdev script}. */
    public static Path scripts() {
        return config().resolve("scripts");
    }

    /**
     * A caller's own colour for each block, for the pictures {@code /lcdev look}
     * draws. A map colour is what a map would draw a block in, which for a mod's
     * blocks is often nothing like its texture.
     */
    public static Path colours() {
        return config().resolve("colours.json");
    }

    /** What {@code /lcdev look} writes: a plot as text and as pictures. */
    public static Path views() {
        return config().resolve("views");
    }

    /**
     * A file named by a caller, or null where the name leaves the folder.
     *
     * <p>By containment, not by a list of characters to refuse: a list is what let
     * {@code ..} through an export name once. The folder itself is refused too,
     * since a name that resolves to it names no file.
     */
    @javax.annotation.Nullable
    public static Path inside(Path root, String name) {
        Path file;
        try {
            file = root.resolve(name).toAbsolutePath().normalize();
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
        return file.startsWith(root) && !file.equals(root) ? file : null;
    }

    private static Path config() {
        return Path.of("config", NAME).toAbsolutePath().normalize();
    }
}
