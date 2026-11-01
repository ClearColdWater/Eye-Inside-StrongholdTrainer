package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    public BeliefDigest begin(long worldSeed, int chunkX, int chunkZ,
                              JsonObject config)
            throws BackendException {
        JsonObject params = new JsonObject();
        params.addProperty("worldSeed", worldSeed);
        params.addProperty("chunkX", chunkX);
        params.addProperty("chunkZ", chunkZ);
        if (config != null) {
            params.add("config", config);
        }
        return parseDigest(backend.request("begin", params, ANALYSIS_TIMEOUT_MS));
    }

    public void configure(JsonObject config) throws BackendException {
        JsonObject params = new JsonObject();
        params.add("config", config);
        backend.request("configure", params, SELECT_TIMEOUT_MS);
    }

    public BeliefDigest step(List<Long> actionFrontiers) throws BackendException {
        JsonArray hashes = new JsonArray();
        for (Long hash : actionFrontiers) {
            hashes.add(Long.toString(hash));
        }
        JsonObject params = new JsonObject();
        params.add("action_frontiers", hashes);
        return parseDigest(backend.request("step", params, ANALYSIS_TIMEOUT_MS));
    }

    private static BeliefDigest parseDigest(JsonObject result) throws BackendException {
        JsonElement digestElement = result.get("belief_digest");
        if (digestElement == null) {
            return null;
        }
        if (!digestElement.isJsonObject()) {
            throw new BackendException(BackendError.IO_ERROR, "belief_digest must be an object");
        }
        JsonObject digest = digestElement.getAsJsonObject();
        JsonElement probabilitiesElement = digest.get("subtree_portal_prob");
        if (probabilitiesElement == null || !probabilitiesElement.isJsonObject()) {
            throw new BackendException(BackendError.IO_ERROR,
                    "missing subtree_portal_prob");
        }

        Map<Long, Double> probabilities = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry
                : probabilitiesElement.getAsJsonObject().entrySet()) {
            probabilities.put(Long.parseLong(entry.getKey()), entry.getValue().getAsDouble());
        }
        if (probabilities.isEmpty()) {
            return null;
        }
        return new BeliefDigest(probabilities);
    }
}
