package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

public final class EyeInsideSession {
    private static final long ANALYSIS_TIMEOUT_MS = 30000L;
    private static final long SELECT_TIMEOUT_MS = 5000L;

    private final EyeInsideBackend backend;

    public EyeInsideSession(EyeInsideBackend backend) {
        this.backend = backend;
    }

    public void selectEnvironment(String environment) throws BackendException {
        JsonObject params = new JsonObject();
        params.addProperty("environment", environment);
        backend.request("select_env", params, SELECT_TIMEOUT_MS);
    }

    public void selectModel(String model) throws BackendException {
        JsonObject params = new JsonObject();
        params.addProperty("model", model);
        backend.request("select_model", params, SELECT_TIMEOUT_MS);
    }

    public Update begin(long worldSeed, int chunkX, int chunkZ, JsonObject config)
            throws BackendException {
        JsonObject params = new JsonObject();
        params.addProperty("worldSeed", worldSeed);
        params.addProperty("chunkX", chunkX);
        params.addProperty("chunkZ", chunkZ);
        params.add("config", config);
        return new Update(backend.request("begin", params, ANALYSIS_TIMEOUT_MS));
    }

    public Update configure(JsonObject config) throws BackendException {
        JsonObject params = new JsonObject();
        params.add("config", config);
        return new Update(backend.request("configure", params, SELECT_TIMEOUT_MS));
    }

    public Update step(List<Long> actionFrontiers) throws BackendException {
        JsonArray hashes = new JsonArray();
        for (Long hash : actionFrontiers) {
            hashes.add(Long.toUnsignedString(hash));
        }
        JsonObject params = new JsonObject();
        params.add("action_frontiers", hashes);
        return new Update(backend.request("step", params, ANALYSIS_TIMEOUT_MS));
    }

    public record Event(String kind, long hash) {
        public JsonObject json() {
            JsonObject event = new JsonObject();
            event.addProperty("kind", kind);
            event.addProperty("hash", Long.toUnsignedString(hash));
            return event;
        }
    }

    public Update events(List<Event> events) throws BackendException {
        JsonArray batch = new JsonArray();
        for (Event event : events) batch.add(event.json());
        JsonObject params = new JsonObject();
        params.add("events", batch);
        return new Update(backend.request("step", params, ANALYSIS_TIMEOUT_MS));
    }

    public Update poll() throws BackendException {
        return new Update(backend.request("poll", new JsonObject(), SELECT_TIMEOUT_MS));
    }

    public void stop() throws BackendException {
        backend.request("stop", new JsonObject(), SELECT_TIMEOUT_MS);
    }

    public JsonObject preview(JsonObject params) throws BackendException {
        return backend.request("preview", params, ANALYSIS_TIMEOUT_MS);
    }

    public BackendCapabilities reloadCores() throws BackendException {
        return BackendCapabilities.parse(backend.request("reload_cores",
                new JsonObject(), ANALYSIS_TIMEOUT_MS));
    }

    public BackendCapabilities capabilities() throws BackendException {
        return BackendCapabilities.parse(backend.request("capabilities",
                new JsonObject(), ANALYSIS_TIMEOUT_MS));
    }

    /** The environment grants visibility independently of the current sampling run. */
    public enum Disclosure { VISITED, KNOWN, LIBRARY, SHORT_CORRIDOR, UNKNOWN_DOOR, UNRESOLVED, DEAD_END, OBSCURED, HIDDEN }

    public static final class Update {
        public final boolean running;
        public final BeliefDigest digest;
        public final Map<Long, Disclosure> mapView;
        public final Set<Long> mapFrontiers;

        private Update(JsonObject result) throws BackendException {
            JsonElement active = result.get("running");
            if (active == null || !active.isJsonPrimitive() || !active.getAsJsonPrimitive().isBoolean()) {
                throw new BackendException(BackendError.IO_ERROR, "missing running flag");
            }
            running = active.getAsBoolean();
            JsonElement value = result.get("belief_digest");
            if (value != null && !value.isJsonObject()) {
                throw new BackendException(BackendError.IO_ERROR, "invalid belief_digest");
            }
            digest = value == null ? null : BeliefDigest.fromJson(value.getAsJsonObject());
            Map<Long, Disclosure> rooms = new HashMap<>();
            if (result.has("map_view")) {
                try {
                    for (var entry : result.getAsJsonObject("map_view").entrySet()) {
                        rooms.put(Long.parseUnsignedLong(entry.getKey()),
                                Disclosure.valueOf(entry.getValue().getAsString().toUpperCase(Locale.ROOT)));
                    }
                } catch (RuntimeException ex) {
                    throw new BackendException(BackendError.IO_ERROR, "Invalid map_view", ex);
                }
            }
            mapView = Map.copyOf(rooms);
            Set<Long> leaves = new HashSet<>();
            if (result.has("map_frontiers")) {
                try {
                    for (var entry : result.getAsJsonArray("map_frontiers")) {
                        long id = Long.parseUnsignedLong(entry.getAsString());
                        if (!rooms.containsKey(id) || rooms.get(id) == Disclosure.VISITED || !leaves.add(id))
                            throw new IllegalArgumentException("Invalid observation leaf");
                    }
                } catch (RuntimeException ex) {
                    throw new BackendException(BackendError.IO_ERROR, "Invalid map_frontiers", ex);
                }
            }
            mapFrontiers = Set.copyOf(leaves);
        }
    }
}
