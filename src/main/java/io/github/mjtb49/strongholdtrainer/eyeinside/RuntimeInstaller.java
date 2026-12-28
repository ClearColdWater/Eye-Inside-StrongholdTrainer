package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.FileVisitResult.CONTINUE;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Installs the offline runtime on the control thread, independently of Minecraft. */
public final class RuntimeInstaller {
    private static final String MANIFEST = "/eye-inside-install/manifest.json";
    private static final String PAYLOAD = "/eye-inside-install/payload.zip";
    private static final String CONFIG = "config.json";
    private static final List<String> TARGETS = List.of("runtime", "bundled-cores", CONFIG, RuntimeBundle.RECEIPT);

    private final Path root;
    private final Path work;
    private final Path stage;
    private final Path previous;
    private final Path switching;
    private final Path owner;
    private final PrintWriter log;
    private final Consumer<String> status;

    private RuntimeInstaller(Path root, PrintWriter log, Consumer<String> status) {
        this.root = root;
        this.work = root.resolve(".runtime-install");
        this.stage = work.resolve("new");
        this.previous = work.resolve("previous");
        this.switching = work.resolve("switching");
        this.owner = work.resolve(".eye-inside-staging");
        this.log = log;
        this.status = status;
    }

    public static boolean hasBundle() {
        // A partial package must fail visibly. A source build has neither resource.
        return RuntimeInstaller.class.getResource(MANIFEST) != null
                || RuntimeInstaller.class.getResource(PAYLOAD) != null;
    }

    public static void install(Path gameDir, boolean force, Consumer<String> status) throws IOException {
        if (!hasBundle() && !force) return;
        try (InputStream manifest = RuntimeInstaller.class.getResourceAsStream(MANIFEST);
             InputStream payload = RuntimeInstaller.class.getResourceAsStream(PAYLOAD)) {
            install(gameDir, force, status, manifest, payload);
        }
    }

    /** Exercise the exact same installation path with a local package before building the JAR. */
    public static void install(Path gameDir, boolean force, Consumer<String> status,
                               Path manifest, Path payload) throws IOException {
        try (InputStream json = Files.newInputStream(manifest);
             InputStream zip = Files.newInputStream(payload)) {
            install(gameDir, force, status, json, zip);
        }
    }

    private static void install(Path gameDir, boolean force, Consumer<String> status,
                                InputStream manifest, InputStream payload) throws IOException {
        Files.createDirectories(gameDir);
        Path root = gameDir.toRealPath().resolve(".eye_inside_next");
        ensureDirectory(root);
        Path logs = root.resolve("logs");
        ensureDirectory(logs);
        try (PrintWriter log = new PrintWriter(Files.newBufferedWriter(logs.resolve("install.log"),
                UTF_8, CREATE, APPEND, NOFOLLOW_LINKS), true)) {
            log.println(Instant.now() + (force ? " Repair" : " Startup"));
            try (FileChannel channel = FileChannel.open(root.resolve(".install.lock"), CREATE, WRITE, NOFOLLOW_LINKS);
                 FileLock lock = channel.tryLock()) {
                if (lock == null) throw new IOException("Another Eye Inside installation is in progress");
                RuntimeInstaller installer = new RuntimeInstaller(root, log, status);
                installer.recover();
                if (manifest == null || payload == null) {
                    throw new IOException("This JAR lacks the offline runtime. Use a complete platform JAR.");
                }
                installer.run(new String(manifest.readAllBytes(), UTF_8), payload, force);
            } catch (OverlappingFileLockException e) {
                throw new IOException("Another Eye Inside installation is in progress", e);
            } catch (IOException | RuntimeException e) {
                e.printStackTrace(log);
                throw e;
            }
        }
    }

    private void report(String message) {
        log.println(message);
        status.accept(message);
    }

    private void run(String manifest, InputStream payload, boolean force) throws IOException {
        RuntimeBundle bundle = RuntimeBundle.parse(manifest);
        bundle.checkPlatform();
        report("Checking Eye Inside " + bundle.version + "...");
        String installed;
        try {
            installed = readOptional(root.resolve(RuntimeBundle.RECEIPT));
        } catch (CharacterCodingException e) {
            installed = null;
        }
        boolean preserve = containsExtraFiles(installed);
        JsonObject config = new JsonObject();
        try {
            String text = readOptional(root.resolve(CONFIG));
            if (text != null) config = new JsonParser().parse(text).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException | CharacterCodingException e) {
            // Keep malformed user settings available for manual recovery.
            log.println("Invalid config.json, retaining a backup: " + e.getMessage());
            preserve = true;
        }
        if (!force && !preserve && manifest.equals(installed)
                && new JsonPrimitive(bundle.python).equals(config.get("pythonExecutable"))
                && new JsonPrimitive(bundle.entry).equals(config.get("backendEntry"))
                && bundle.intact(root)) {
            report("Eye Inside " + bundle.version + " verified");
            return;
        }

        Files.createDirectory(work);
        try {
            Files.createFile(owner);
            Files.createDirectory(stage);
            Files.createDirectory(previous);
            report("Extracting and verifying the offline runtime...");
            bundle.extract(payload, stage);
            config.addProperty("pythonExecutable", bundle.python);
            config.addProperty("backendEntry", bundle.entry);
            Files.writeString(stage.resolve(CONFIG), config + "\n");
            Files.writeString(stage.resolve(RuntimeBundle.RECEIPT), manifest);
            report("Testing the bundled Python and backend...");
            probe(bundle.version);
            report("Installing Eye Inside " + bundle.version + "...");
            if (preserve) Files.createFile(work.resolve("keep-previous"));
            Files.createFile(switching);
            for (String name : TARGETS) {
                Path live = root.resolve(name);
                if (exists(live)) move(live, previous.resolve(name));
                move(stage.resolve(name), live);
            }
            Files.delete(switching); // Commit only after all four moves have completed.
        } catch (IOException | RuntimeException failure) {
            try {
                recover();
            } catch (IOException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
        recover();
        report("Eye Inside " + bundle.version + " installed");
    }

    private void probe(String version) throws IOException {
        EyeInsideBackend backend = null;
        try {
            backend = new EyeInsideBackend(EyeInsideConfig.load(stage), version, () -> {});
            BackendCapabilities capabilities = backend.start(); // protocol 2 hello + capabilities
            log.println("Backend " + backend.getBackendVersion() + ", cores: " + capabilities.cores.size());
            if (capabilities.cores.isEmpty() || !capabilities.coreErrors.isEmpty()) {
                throw new IOException("Bundled core check failed: " + capabilities.coreErrors);
            }
        } catch (BackendException e) {
            if (backend != null && Files.isRegularFile(backend.getLogFile(), NOFOLLOW_LINKS)) {
                log.println(Files.readString(backend.getLogFile()));
            }
            throw new IOException("Bundled backend check failed (" + e.error + "): " + e.getMessage(), e);
        } finally {
            if (backend != null) backend.close();
        }
    }

    // On Windows the OS or a scanner can retain handles briefly after the probe exits.
    private static void move(Path source, Path target) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                Files.move(source, target, ATOMIC_MOVE);
                return;
            } catch (AccessDeniedException busy) {
                if (attempt >= 32) throw busy;
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw busy;
                }
            }
        }
    }

    // Each target moves live -> previous, then new -> live. During recovery an absent
    // 'new' means the second move happened. Undo it first, even on a fresh installation.
    // Repeating recovery after a second interruption is therefore safe.
    private void recover() throws IOException {
        if (!exists(work)) return;
        if (!Files.isDirectory(work, NOFOLLOW_LINKS)) throw new IOException("Invalid staging path: " + work);
        if (!Files.isRegularFile(owner, NOFOLLOW_LINKS)) {
            // Never recursively remove an unrecognized directory.
            Files.delete(work);
            return;
        }
        if (exists(switching)) {
            report("Restoring the previous Eye Inside installation...");
            if (!exists(stage) || !exists(previous)) throw new IOException("Incomplete backup in " + work);
            for (String name : TARGETS) {
                Path live = root.resolve(name);
                Path incoming = stage.resolve(name);
                Path backup = previous.resolve(name);
                if (!exists(incoming)) move(live, incoming);
                if (exists(backup)) move(backup, live);
            }
            Files.delete(switching);
            Files.deleteIfExists(work.resolve("keep-previous"));
        }
        if (exists(previous) && exists(work.resolve("keep-previous"))) {
            Path backup = root.resolve("backup-" + UUID.randomUUID());
            move(previous, backup);
            log.println("Preserved unrecognized files in " + backup);
        }
        Files.walkFileTree(work, new SafeVisitor() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                rejectLink(file, attrs);
                if (!file.equals(owner)) Files.delete(file);
                return CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                if (dir.equals(work)) Files.delete(owner);
                Files.delete(dir);
                return CONTINUE;
            }
        });
    }

    // Check every component before reading installed files. Unknown files in a managed
    // tree are kept in a backup on replacement. User cores/ and logs/ never move.
    private boolean containsExtraFiles(String receipt) throws IOException {
        RuntimeBundle inventory = null;
        if (receipt != null) {
            try {
                inventory = RuntimeBundle.parse(receipt);
            } catch (IOException e) {
                log.println("Invalid installed manifest: " + e.getMessage());
            }
        }
        RuntimeBundle installed = inventory;
        class InventoryCheck extends SafeVisitor {
            boolean extra;
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                rejectLink(file, attrs);
                String name = root.relativize(file).toString().replace(File.separatorChar, '/');
                if (installed == null || !installed.contains(name)) extra = true;
                return CONTINUE;
            }
        }
        InventoryCheck check = new InventoryCheck();
        for (String name : List.of("runtime", "bundled-cores")) {
            Path dir = root.resolve(name);
            if (exists(dir)) Files.walkFileTree(dir, check);
        }
        return check.extra;
    }

    private static class SafeVisitor extends SimpleFileVisitor<Path> {
        @Override
        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
            // A Windows junction can report both isDirectory() and isOther().
            rejectLink(dir, attrs);
            return CONTINUE;
        }
    }

    private static void rejectLink(Path path, BasicFileAttributes attrs) throws IOException {
        if (attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("Unsafe installation path: " + path);
    }

    private static boolean exists(Path path) throws IOException {
        try {
            rejectLink(path, Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS));
            return true;
        } catch (NoSuchFileException e) {
            return false;
        }
    }

    private static String readOptional(Path file) throws IOException {
        return exists(file) ? Files.readString(file) : null;
    }

    private static void ensureDirectory(Path path) throws IOException {
        if (!exists(path)) Files.createDirectory(path);
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw new IOException("Expected a directory: " + path);
    }
}
