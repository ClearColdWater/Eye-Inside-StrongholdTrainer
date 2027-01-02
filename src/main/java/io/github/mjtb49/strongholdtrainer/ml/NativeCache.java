package io.github.mjtb49.strongholdtrainer.ml;

import java.nio.file.Path;

/** Choose the cache before TensorFlow's first static initializer, which cannot be retried. */
public final class NativeCache {
    private static final String PROPERTY = "org.bytedeco.javacpp.cachedir";
    // The Windows JAR contains about 116 MiB of uncompressed DLLs.
    private static final long RESERVE = 160L << 20;

    private NativeCache() {}

    public static Path select(Path game, long homeFree) {
        if (System.getProperty(PROPERTY) != null || homeFree >= RESERVE
                || game.toFile().getUsableSpace() < RESERVE) return null;
        Path cache = game.toAbsolutePath().resolve(".eye_inside_next").resolve("javacpp");
        System.setProperty(PROPERTY, cache.toString());
        return cache;
    }

    public static void restore(Path selected) {
        if (selected != null && selected.toString().equals(System.getProperty(PROPERTY)))
            System.clearProperty(PROPERTY);
    }
}
