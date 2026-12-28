package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class BackendCapabilities {
    public static final class FilterCore {
        public final String id, name, version;
        public final List<ParticleSettings.Field> fields;
        public final String unavailableReason;

        private FilterCore(String id, String reason) {
            this.id = id;
            name = id;
            version = "";
            fields = Collections.emptyList();
            unavailableReason = reason;
        }

        private FilterCore(JsonObject spec) throws BackendException {
            id = requiredString(spec, "id");
            name = requiredString(spec, "name");
            version = requiredString(spec, "version");
            unavailableReason = null;
            List<ParticleSettings.Field> parsed = new ArrayList<>();
            for (JsonElement field : spec.getAsJsonArray("fields")) {
                parsed.add(new ParticleSettings.Field(field.getAsJsonObject()));
            }
            fields = Collections.unmodifiableList(parsed);
        }

        public String versionedName() {
            if (unavailableReason != null) return id + " (unavailable)";
            String suffix = " " + version;
            return name.endsWith(suffix) ? name : name + suffix;
        }
    }

    public static final class Model {
        public final String id;
        public final String kind;
        public final String displayName;
        public final boolean available;
        public final String reason;
        public final EyeInsideConfigSchema config;

        private Model(String id, String kind, String displayName, boolean available,
                      String reason, EyeInsideConfigSchema config) {
            this.id = id;
            this.kind = kind;
            this.displayName = displayName;
            this.available = available;
            this.reason = reason;
            this.config = config;
        }
    }

    public static final class Environment {
        public final String id;
        public final String displayName;
        public final EyeInsideConfigSchema config;
        public final List<Model> models;

        private Environment(String id, String displayName,
                            EyeInsideConfigSchema config, List<Model> models) {
            this.id = id;
            this.displayName = displayName;
            this.config = config;
            this.models = Collections.unmodifiableList(models);
        }

        public Model findModel(String modelId) {
            for (Model model : models) {
                if (model.id.equals(modelId)) {
                    return model;
                }
            }
            return null;
        }

        public Model defaultModel() {
            for (Model model : models) {
                if (model.available) {
                    return model;
                }
            }
            return null;
        }
    }

    public final int environmentCount;
    public final List<Environment> environments;
    public final List<FilterCore> cores;
    public final Map<String, String> coreErrors;
    public final FilterCore defaultCore;
    public final int threads;

    private BackendCapabilities(List<Environment> environments, JsonObject result)
            throws BackendException {
        this.environments = Collections.unmodifiableList(environments);
        this.environmentCount = environments.size();
        try {
            List<FilterCore> parsed = new ArrayList<>();
            for (JsonElement core : result.getAsJsonArray("cores")) {
                parsed.add(new FilterCore(core.getAsJsonObject()));
            }
            cores = Collections.unmodifiableList(parsed);
            Map<String, String> errors = new LinkedHashMap<>();
            if (result.has("core_errors")) {
                for (Map.Entry<String, JsonElement> entry : result.getAsJsonObject("core_errors").entrySet()) {
                    errors.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
            coreErrors = Collections.unmodifiableMap(errors);
            defaultCore = selection(requiredString(result, "default_core"));
            threads = result.get("threads").getAsInt();
            if (threads <= 0) {
                throw new IllegalArgumentException("Invalid thread count");
            }
        } catch (RuntimeException e) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "Invalid particle filter configuration: " + e.getMessage(), e);
        }
    }

    public FilterCore findCore(String id) {
        for (FilterCore core : cores) {
            if (core.id.equals(id)) return core;
        }
        return null;
    }

    // Keep unavailable selections separate from the list of usable cores. A
    // conflicting add-on may have an error even when its bundled namesake works.
    public FilterCore selection(String id) {
        FilterCore core = findCore(id);
        return core != null ? core : new FilterCore(id, coreErrors.getOrDefault(id, "Core is missing."));
    }

    public Environment findEnvironment(String environmentId) {
        for (Environment environment : environments) {
            if (environment.id.equals(environmentId)) {
                return environment;
            }
        }
        return null;
    }

    public Model findModel(String environmentId, String modelId) {
        Environment environment = findEnvironment(environmentId);
        return environment == null ? null : environment.findModel(modelId);
    }

    public Environment defaultEnvironment() {
        for (Environment environment : environments) {
            if (environment.defaultModel() != null) {
                return environment;
            }
        }
        return null;
    }

    public static BackendCapabilities parse(JsonObject result) throws BackendException {
        JsonElement environmentsElement = result.get("environments");
        if (environmentsElement == null || !environmentsElement.isJsonArray()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "missing environments array");
        }

        List<Environment> environments = new ArrayList<>();
        JsonArray environmentsArray = environmentsElement.getAsJsonArray();
        for (JsonElement environmentElement : environmentsArray) {
            if (!environmentElement.isJsonObject()) {
                throw new BackendException(BackendError.CAPABILITIES_INVALID,
                        "environment must be an object");
            }
            JsonObject environment = environmentElement.getAsJsonObject();
            String environmentId = requiredString(environment, "id");
            String environmentName = optionalString(environment, "displayName", environmentId);
            EyeInsideConfigSchema environmentConfig =
                    EyeInsideConfigSchema.parse(environment.get("config"), environmentName);

            JsonElement modelsElement = environment.get("models");
            if (modelsElement == null || !modelsElement.isJsonArray()) {
                throw new BackendException(BackendError.CAPABILITIES_INVALID,
                        "missing models for " + environmentId);
            }

            List<Model> models = new ArrayList<>();
            for (JsonElement modelElement : modelsElement.getAsJsonArray()) {
                if (!modelElement.isJsonObject()) {
                    throw new BackendException(BackendError.CAPABILITIES_INVALID,
                            "model must be an object");
                }
                JsonObject model = modelElement.getAsJsonObject();
                String modelId = requiredString(model, "id");
                String displayName = optionalString(model, "displayName", modelId);
                String kind = optionalString(model, "kind", "belief");
                boolean available = !model.has("available")
                        || model.get("available").getAsBoolean();
                String reason = optionalString(model, "reason", "");
                EyeInsideConfigSchema modelConfig =
                        EyeInsideConfigSchema.parse(model.get("config"), displayName);
                models.add(new Model(modelId, kind, displayName, available, reason, modelConfig));
            }
            environments.add(new Environment(
                    environmentId, environmentName, environmentConfig, models));
        }
        return new BackendCapabilities(environments, result);
    }

    private static String requiredString(JsonObject object, String name)
            throws BackendException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isEmpty()) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "missing " + name);
        }
        return element.getAsString();
    }

    private static String optionalString(JsonObject object, String name, String fallback) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) {
            return fallback;
        }
        return element.getAsString();
    }
}
