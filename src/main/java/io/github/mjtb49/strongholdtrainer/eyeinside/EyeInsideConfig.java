package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class EyeInsideConfig {
    public final Path root;
    public final Path pythonExecutable;
    public final Path backendEntry;
    public final Path logsDirectory;

    private EyeInsideConfig(Path root, Path pythonExecutable, Path backendEntry,
                            Path logsDirectory) {
        this.root = root;
        this.pythonExecutable = pythonExecutable;
        this.backendEntry = backendEntry;
        this.logsDirectory = logsDirectory;
    }

    public static EyeInsideConfig load(Path root) throws BackendException {
        Path configFile = root.resolve("config.json");
        if (!Files.isRegularFile(configFile)) {
            throw new BackendException(BackendError.CONFIG_MISSING, configFile.toString());
        }

        JsonObject config;
        try {
            String content = new String(Files.readAllBytes(configFile), StandardCharsets.UTF_8);
            config = new JsonParser().parse(content).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            throw new BackendException(BackendError.CONFIG_INVALID,
                    configFile + ": " + e.getMessage());
        }

        String python = string(config, "pythonExecutable");
        String entry = string(config, "backendEntry");
        Path pythonExecutable = root.resolve(python);
        Path backendEntry = root.resolve(entry);

        if (!Files.isRegularFile(pythonExecutable)) {
            throw new BackendException(BackendError.PYTHON_MISSING, pythonExecutable.toString());
        }
        if (!Files.isRegularFile(backendEntry)) {
            throw new BackendException(BackendError.ENTRY_MISSING, backendEntry.toString());
        }

        Path logsDirectory = root.resolve("logs");
        try {
            Files.createDirectories(logsDirectory);
        } catch (IOException e) {
            throw new BackendException(BackendError.LOG_UNAVAILABLE,
                    logsDirectory + ": " + e.getMessage());
        }

        return new EyeInsideConfig(root, pythonExecutable, backendEntry, logsDirectory);
    }

    private static String string(JsonObject object, String name) throws BackendException {
        JsonElement value = object.get(name);
        if (value == null || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isEmpty()) {
            throw new BackendException(BackendError.CONFIG_INVALID, "missing " + name);
        }
        return value.getAsString();
    }
}
