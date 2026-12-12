package com.rinkynooble.lostcitiesdevtool.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/**
 * The text of a pack's file, for the two listeners that read every Lost Cities file at
 * the same moment of a datapack load.
 *
 * <p>Not every pack can be read from two threads at once. KubeJS hands out a file's bytes
 * from a holder it empties as each reader finishes, so a second reader in that instant
 * gets none: the asset check then called a good file unreadable, and the variant keys of
 * a file read so were left out until the next reload without a word. One file is read at
 * a time here, and a file that fails is asked for again, since another mod can be the
 * other reader.
 */
public final class AssetText {

    private static final int TRIES = 4;
    private static final Object ONE_AT_A_TIME = new Object();

    private AssetText() {
    }

    /** Opens the file, afresh each time. */
    public interface Source {
        InputStream open() throws IOException;
    }

    /**
     * Read a file whole, its line ends as {@code \n}.
     *
     * @throws IOException where every try failed, saying what the last one met
     */
    public static String read(Source source) throws IOException {
        Exception last = null;
        for (int i = 0; i < TRIES; i++) {
            synchronized (ONE_AT_A_TIME) {
                // Joined, not reduced. `reduce` with `+` copies everything read so far for
                // every line. Measured on a 5268 line palette: 56ms against 1ms.
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(source.open(), StandardCharsets.UTF_8))) {
                    return reader.lines().collect(Collectors.joining("\n"));
                } catch (IOException | RuntimeException e) {
                    last = e;
                }
            }
        }
        throw new IOException(last.toString(), last);
    }
}
