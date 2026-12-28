package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;

import java.util.LinkedHashMap;
import java.util.Map;

public final class EyeInsideSettings {
    private EyeInsideSettings() {
    }

    public static boolean showStandardError() {
        return OptionTracker.getBoolean(OptionTracker.Option.EYE_STANDARD_ERROR);
    }

    public static boolean showDoorEss() {
        return OptionTracker.getBoolean(OptionTracker.Option.EYE_DOOR_ESS);
    }

    public static boolean showEvidenceEss() {
        return OptionTracker.getBoolean(OptionTracker.Option.EYE_EVIDENCE_ESS);
    }

    public static boolean showSamplingDetails() {
        return OptionTracker.getBoolean(OptionTracker.Option.EYE_SAMPLING_DETAILS);
    }

    public static boolean paused() {
        return OptionTracker.getBoolean(OptionTracker.Option.EYE_PAUSED);
    }

    public static void togglePause() {
        OptionTracker.setOption(OptionTracker.Option.EYE_PAUSED, new JsonPrimitive(!paused()));
        OptionTracker.writeOptions();
        EyeInsideRuntime.get().configure();
    }

    private static JsonObject particleConfig() {
        JsonElement config = rootConfig().get(modelScopeKey("eye_belief"));
        return config != null && config.isJsonObject() ? config.getAsJsonObject() : new JsonObject();
    }

    public static String repetitionMode() {
        JsonElement mode = particleConfig().get("repetition_mode");
        return mode != null && mode.isJsonPrimitive() && ParticleSettings.MODES.contains(mode.getAsString())
                ? mode.getAsString() : "single";
    }

    public static ParticleSettings loadParticles(BackendCapabilities capabilities) {
        return new ParticleSettings(capabilities, particleConfig());
    }

    public static String selectedCoreId(BackendCapabilities capabilities) {
        JsonElement value = particleConfig().get("core");
        return value != null && value.isJsonPrimitive() && !value.getAsString().isEmpty()
                ? value.getAsString() : capabilities.defaultCore.id;
    }

    public static void saveParticles(ParticleSettings draft) {
        JsonObject root = copyRootConfig();
        root.add(modelScopeKey("eye_belief"), draft.snapshot());
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_CONFIG, root);
        OptionTracker.writeOptions();
        EyeInsideRuntime.get().configure();
    }

    public static String environmentScopeKey(String environmentId) {
        return "environment:" + environmentId;
    }

    public static String modelScopeKey(String modelId) {
        return "model:" + modelId;
    }

    public static Map<String, JsonElement> loadValues(String scopeKey,
                                                      EyeInsideConfigSchema schema) {
        Map<String, JsonElement> values = new LinkedHashMap<>();
        if (schema == null) {
            return values;
        }
        JsonObject root = rootConfig();
        JsonObject stored = root.has(scopeKey) && root.get(scopeKey).isJsonObject()
                ? root.getAsJsonObject(scopeKey)
                : new JsonObject();
        for (EyeInsideConfigSchema.Field field : schema.allFields()) {
            JsonElement candidate = stored.get(field.id);
            if (isValidValue(field, candidate)) {
                values.put(field.id, candidate);
            } else {
                values.put(field.id, field.defaultValue);
            }
        }
        return values;
    }

    public static void saveValues(String scopeKey,
                                  EyeInsideConfigSchema schema,
                                  Map<String, JsonElement> values) {
        JsonObject root = copyRootConfig();
        JsonObject nonDefault = new JsonObject();
        if (schema != null) {
            for (EyeInsideConfigSchema.Field field : schema.allFields()) {
                JsonElement value = values.get(field.id);
                if (value != null && !field.defaultValue.equals(value)) {
                    nonDefault.add(field.id, value);
                }
            }
        }
        if (nonDefault.size() == 0) {
            root.remove(scopeKey);
        } else {
            root.add(scopeKey, nonDefault);
        }
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_CONFIG, root);
        OptionTracker.writeOptions();
    }

    public static JsonObject buildConfigPayload(BackendCapabilities capabilities,
                                                String environmentId,
                                                String modelId) {
        JsonObject payload = new JsonObject();
        BackendCapabilities.Environment environment = capabilities == null
                ? null : capabilities.findEnvironment(environmentId);
        BackendCapabilities.Model model = environment == null
                ? null : environment.findModel(modelId);

        payload.add("environment", toJsonObject(loadValues(
                environmentScopeKey(environmentId),
                environment == null ? null : environment.config)));
        if ("eye_belief".equals(modelId) && capabilities != null) {
            payload.add("model", loadParticles(capabilities).payload(paused()));
        } else {
            payload.add("model", toJsonObject(loadValues(
                    modelScopeKey(modelId), model == null ? null : model.config)));
        }
        return payload;
    }

    private static JsonObject toJsonObject(Map<String, JsonElement> map) {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : map.entrySet()) {
            obj.add(entry.getKey(), entry.getValue());
        }
        return obj;
    }

    private static boolean isValidValue(EyeInsideConfigSchema.Field field,
                                        JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return false;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        switch (field.type) {
            case BOOLEAN:
                return primitive.isBoolean();
            case ENUM:
                if (!primitive.isString()) {
                    return false;
                }
                String target = primitive.getAsString();
                for (EyeInsideConfigSchema.EnumOption option : field.options) {
                    if (option.id.equals(target)) {
                        return true;
                    }
                }
                return false;
            case INT:
                if (!primitive.isNumber()) {
                    return false;
                }
                double rawDouble = primitive.getAsDouble();
                long longVal = primitive.getAsLong();
                if (rawDouble != (double) longVal) {
                    return false;
                }
                if (field.min != null && longVal < field.min.longValue()) {
                    return false;
                }
                if (field.max != null && longVal > field.max.longValue()) {
                    return false;
                }
                return true;
            case FLOAT:
                if (!primitive.isNumber()) {
                    return false;
                }
                double value = primitive.getAsDouble();
                if (Double.isNaN(value) || Double.isInfinite(value)) {
                    return false;
                }
                if (field.min != null && value < field.min) {
                    return false;
                }
                if (field.max != null && value > field.max) {
                    return false;
                }
                return true;
            default:
                return false;
        }
    }

    private static JsonObject rootConfig() {
        JsonElement element = OptionTracker.getOption(OptionTracker.Option.EYE_INSIDE_CONFIG);
        if (element != null && element.isJsonObject()) {
            return element.getAsJsonObject();
        }
        return new JsonObject();
    }

    private static JsonObject copyRootConfig() {
        JsonObject source = rootConfig();
        JsonObject copy = new JsonObject();
        for (Map.Entry<String, JsonElement> entry : source.entrySet()) {
            if (entry.getValue() != null && entry.getValue().isJsonObject()) {
                JsonObject childCopy = new JsonObject();
                for (Map.Entry<String, JsonElement> child
                        : entry.getValue().getAsJsonObject().entrySet()) {
                    childCopy.add(child.getKey(), child.getValue());
                }
                copy.add(entry.getKey(), childCopy);
            }
        }
        return copy;
    }
}
