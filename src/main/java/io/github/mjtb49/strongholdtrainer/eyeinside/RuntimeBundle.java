package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Inventory shared by the packaged archive and the installed runtime. */
final class RuntimeBundle {
    static final String RECEIPT = "install-manifest.json";
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?");

    private int schema;
    String version;
    private String platform;
    String python;
    String entry;
    private String sha256;
    private Map<String, String> files;

    static RuntimeBundle parse(String json) throws IOException {
        RuntimeBundle bundle;
        try {
            bundle = new Gson().fromJson(json, RuntimeBundle.class);
        } catch (JsonParseException e) {
            throw new IOException("Invalid Eye Inside installation manifest", e);
        }
        if (bundle == null || bundle.schema != 1 || bundle.version == null || bundle.version.isBlank()
                || bundle.platform == null || bundle.sha256 == null || !SHA256.matcher(bundle.sha256).matches()
                || bundle.python == null || !bundle.python.startsWith("runtime/python/")
                || !"runtime/backend/server.py".equals(bundle.entry)
                || bundle.files == null || !bundle.files.containsKey(bundle.python)
                || !bundle.files.containsKey(bundle.entry)
                || bundle.files.keySet().stream().noneMatch(path -> path.startsWith("bundled-cores/"))) {
            throw new IOException("Incomplete or unsupported Eye Inside installation manifest");
        }
        for (var file : bundle.files.entrySet()) {
            checkPath(file.getKey());
            if (file.getValue() == null || !SHA256.matcher(file.getValue()).matches()) {
                throw new IOException("Invalid SHA-256 for " + file.getKey());
            }
        }
        return bundle;
    }

    private static void checkPath(String path) throws IOException {
        if (!(path.startsWith("runtime/python/") || path.startsWith("runtime/backend/")
                || path.startsWith("bundled-cores/")) || path.contains("\\") || path.contains(":")
                || path.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Unexpected installation path: " + path);
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ") || DEVICE.matcher(part).matches()) {
                throw new IOException("Unsafe installation path: " + path);
            }
        }
    }

    void checkPlatform() throws IOException {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) os = "windows";
        else if (os.startsWith("mac") || os.equals("darwin")) os = "macos";
        if (arch.equals("amd64") || arch.equals("x86_64")) arch = "x64";
        if (arch.equals("aarch64")) arch = "arm64";
        String host = os + "-" + arch;
        if (!platform.equals(host) || !Set.of("windows-x64", "linux-x64", "macos-arm64", "macos-x64").contains(host)) {
            throw new IOException("Eye Inside JAR is for " + platform + ". This Java runtime is " + host + ".");
        }
    }

    boolean contains(String path) {
        return files.containsKey(path);
    }

    boolean intact(Path root) throws IOException {
        if (!Files.isExecutable(root.resolve(python))) return false;
        for (var file : files.entrySet()) {
            Path path = root.resolve(file.getKey());
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return false;
            try (InputStream in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                if (!file.getValue().equals(hashAndCopy(in, OutputStream.nullOutputStream()))) return false;
            }
        }
        return true;
    }

    // Validate the archive and every extracted file in one streaming pass. Never reproduce
    // ZIP permissions, links or other metadata. Only the declared interpreter is executable.
    void extract(InputStream payload, Path stage) throws IOException {
        Set<String> remaining = new HashSet<>(files.keySet());
        MessageDigest digest = sha256();
        try (DigestInputStream raw = new DigestInputStream(new BufferedInputStream(payload), digest);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry item;
            while ((item = zip.getNextEntry()) != null) {
                String name = item.getName();
                if (item.isDirectory() && files.keySet().stream().anyMatch(path -> path.startsWith(name))) {
                    continue;
                }
                if (!remaining.remove(name)) throw new IOException("Unexpected or duplicate ZIP entry: " + name);
                Path file = stage.resolve(name);
                Files.createDirectories(file.getParent());
                try (OutputStream out = Files.newOutputStream(file, CREATE_NEW, NOFOLLOW_LINKS)) {
                    if (!files.get(name).equals(hashAndCopy(zip, out))) {
                        throw new IOException("SHA-256 mismatch for " + name);
                    }
                }
            }
            // ZipInputStream stops at the central directory, which also contributes to the archive hash.
            raw.transferTo(OutputStream.nullOutputStream());
        }
        if (!remaining.isEmpty()) throw new IOException("Missing ZIP entry: " + remaining.iterator().next());
        if (!sha256.equals(HexFormat.of().formatHex(digest.digest()))) {
            throw new IOException("SHA-256 mismatch for payload.zip");
        }
        Path executable = stage.resolve(python);
        if (!Files.isExecutable(executable) && !executable.toFile().setExecutable(true, true)) {
            throw new IOException("Cannot make the bundled Python executable: " + executable);
        }
    }

    private static String hashAndCopy(InputStream input, OutputStream output) throws IOException {
        MessageDigest digest = sha256();
        new DigestInputStream(input, digest).transferTo(output);
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
