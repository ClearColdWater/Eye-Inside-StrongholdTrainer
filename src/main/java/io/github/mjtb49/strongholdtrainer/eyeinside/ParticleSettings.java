package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.eyeinside.BackendCapabilities.FilterCore;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Editable snapshot of a single model. Only explicit overrides reach a core. */
public final class ParticleSettings {
    public static final class Field {
        public final String key, label, type, description, group, subgroup, condition, rule;
        public final JsonElement initial;
        public final boolean dynamic, advanced;
        public final Map<String, String> options = new LinkedHashMap<>();
        private final JsonElement min, max;
        private final boolean exclusiveMin;

        Field(JsonObject json) {
            key = json.get("key").getAsString();
            label = json.get("label").getAsString();
            type = json.get("type").getAsString();
            description = string(json, "description", "");
            group = string(json, "group", "");
            subgroup = string(json, "subgroup", "");
            condition = string(json, "requires_positive", "");
            rule = string(json, "auto_description", "");
            advanced = json.has("advanced") && json.get("advanced").getAsBoolean();
            dynamic = json.has("auto") && json.get("auto").getAsBoolean();
            initial = dynamic ? null : json.get("default");
            min = json.get("min");
            max = json.get("max");
            exclusiveMin = json.has("exclusive_min") && json.get("exclusive_min").getAsBoolean();
            if ("enum".equals(type)) {
                for (JsonElement element : json.getAsJsonArray("options")) {
                    JsonObject option = element.getAsJsonObject();
                    String id = option.get("id").getAsString();
                    options.put(id, string(option, "label", id));
                }
            }
            if (!Arrays.asList("int", "float", "bool", "enum").contains(type)
                    || (dynamic && ("enum".equals(type) || "bool".equals(type)))
                    || (!dynamic && !valid(initial))) {
                throw new IllegalArgumentException("Unsupported field or invalid default for " + key);
            }
        }

        private Field(String key, String label, String description,
                      Number initial, int min, Number max) {
            this.key = key;
            this.label = label;
            this.description = description;
            this.initial = initial == null ? null : new JsonPrimitive(initial);
            this.type = initial instanceof Double ? "float" : "int";
            this.group = this.subgroup = this.condition = this.rule = "";
            this.advanced = false;
            this.dynamic = initial == null;
            this.min = new JsonPrimitive(min);
            this.max = max == null ? null : new JsonPrimitive(max);
            this.exclusiveMin = initial instanceof Double;
        }

        public JsonElement number(String text) {
            try {
                JsonElement value = "int".equals(type)
                        ? new JsonPrimitive(new BigInteger(text.trim()))
                        : new JsonPrimitive(Double.parseDouble(text.trim()));
                return valid(value) ? value : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        public boolean valid(JsonElement value) {
            if (value == null || !value.isJsonPrimitive()) return false;
            if ("enum".equals(type)) return value.getAsJsonPrimitive().isString()
                    && options.containsKey(value.getAsString());
            if ("bool".equals(type)) return value.getAsJsonPrimitive().isBoolean();
            if (!value.getAsJsonPrimitive().isNumber()) return false;
            if ("int".equals(type)) {
                try {
                    BigInteger n = new BigInteger(value.getAsString());
                    return (min == null || n.compareTo(min.getAsBigInteger()) >= (exclusiveMin ? 1 : 0))
                            && (max == null || n.compareTo(max.getAsBigInteger()) <= 0);
                } catch (NumberFormatException e) {
                    return false;
                }
            }
            double x = value.getAsDouble();
            return Double.isFinite(x)
                    && (min == null || (exclusiveMin ? x > min.getAsDouble() : x >= min.getAsDouble()))
                    && (max == null || x <= max.getAsDouble());
        }
    }

    public static final Field BUDGET = new Field("max_mean_seconds", "Mean Time Budget (s)",
            "Target time per run, including pilot rounds. Actual time may vary. Enter a positive number.",
            0.5, 0, null);
    public static final Field RUNS = new Field("runs_per_observation", "Runs per Observation",
            "Includes the first run. Choose 2 to 1,000,000 runs, shared across all cores.",
            20, 2, 1000000);
    public static final Field ANCESTORS = new Field("min_unique_ancestors", "Min. Unique Ancestors",
            "Hide predictions below this count in Single mode. Set to 0 to disable.",
            0, 0, Integer.MAX_VALUE);
    public static final Field THREADS = new Field("thread_count", "Threads",
            "Auto follows the available hardware threads at run time. A manual count must be positive.",
            null, 1, 4294967295L);
    public static final Field SEED = new Field("seed", "Sampler Seed",
            "Base seed for reproducible sampling. Zero is a valid seed.",
            42, 0, Integer.MAX_VALUE);
    public static final List<String> MODES = Arrays.asList("single", "fixed", "continuous");

    private final JsonObject state;
    private final JsonObject common;
    private final JsonObject cores;
    public final BackendCapabilities capabilities;
    public FilterCore core;
    private String mode;
    private boolean paused;

    public ParticleSettings(BackendCapabilities capabilities, JsonObject stored) {
        this.capabilities = capabilities;
        state = new JsonParser().parse(stored.toString()).getAsJsonObject();
        common = child(state, "common");
        cores = child(state, "cores");
        String selected = string(state, "core", "");
        core = selected.isEmpty() ? capabilities.defaultCore : capabilities.selection(selected);
        setMode(string(state, "repetition_mode", "single"));
    }

    public String mode() {
        return mode;
    }

    public void setMode(String value) {
        mode = MODES.contains(value) ? value : "single";
        if ("single".equals(mode)) paused = false;
    }

    public boolean paused() {
        return paused;
    }

    public void setPaused(boolean value) {
        paused = value && !"single".equals(mode);
    }

    public ParticleSettings copy(BackendCapabilities capabilities) {
        ParticleSettings copy = new ParticleSettings(capabilities, snapshot());
        copy.setPaused(paused);
        return copy;
    }

    // Only persistent settings belong in the options file.
    public JsonObject snapshot() {
        state.addProperty("core", core.id);
        state.addProperty("repetition_mode", mode);
        return state;
    }

    private static String string(JsonObject o, String name, String fallback) {
        JsonElement element = o.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    private static JsonObject child(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonObject()) o.add(key, new JsonObject());
        return o.getAsJsonObject(key);
    }

    private JsonObject scope(FilterCore target) {
        return target == null ? common : child(cores, target.id);
    }

    private JsonElement read(FilterCore target, Field field, String member) {
        JsonElement item = scope(target).get(field.key);
        if (item == null || !item.isJsonObject()) return null;
        JsonObject entry = item.getAsJsonObject();
        JsonElement value = entry.get(member);
        return field.type.equals(string(entry, "type", "")) && field.valid(value) ? value : null;
    }

    public boolean inherited(FilterCore target, Field field) {
        return read(target, field, "value") == null;
    }

    public JsonElement value(FilterCore target, Field field) {
        JsonElement override = read(target, field, "value");
        return override != null ? override : field.initial;
    }

    public JsonElement lastManual(FilterCore target, Field field) {
        return read(target, field, "last");
    }

    public void set(FilterCore target, Field field, JsonElement value) {
        JsonObject entry = new JsonObject();
        entry.addProperty("type", field.type);
        if (value != null) {
            entry.add("value", value);
        } else {
            JsonElement previous = read(target, field, "value");
            if (previous != null) entry.add("last", previous);
        }
        scope(target).add(field.key, entry);
    }

    public void resetModel() {
        setMode("single");
        for (Field f : Arrays.asList(BUDGET, RUNS, ANCESTORS, THREADS, SEED)) common.remove(f.key);
    }

    public void resetCore() {
        cores.remove(core.id);
    }

    private JsonObject overrides(FilterCore target, boolean preview) {
        JsonObject result = new JsonObject();
        for (Field field : target.fields) {
            if (preview && field.dynamic) continue;
            JsonElement manual = read(target, field, "value");
            if (manual != null) result.add(field.key, manual);
        }
        return result;
    }

    private JsonObject samplingParams() {
        JsonObject params = new JsonObject();
        params.addProperty("core", core.id);
        params.add(BUDGET.key, value(null, BUDGET));
        JsonElement threads = value(null, THREADS);
        params.add(THREADS.key, threads == null ? new JsonPrimitive(0) : threads);
        return params;
    }

    public JsonObject preview() {
        JsonObject params = samplingParams();
        // Preview the automatic choices even while a manual override is in use.
        params.add("overrides", overrides(core, true));
        return params;
    }

    public JsonObject payload() {
        JsonObject model = samplingParams();
        model.addProperty("repetition_mode", mode);
        model.addProperty("paused", paused);
        for (Field field : Arrays.asList(RUNS, ANCESTORS, SEED)) {
            model.add(field.key, value(null, field));
        }
        JsonObject installed = new JsonObject();
        for (FilterCore target : capabilities.cores) {
            JsonObject settings = overrides(target, false);
            if (settings.size() != 0) installed.add(target.id, settings);
        }
        model.add("cores", installed);
        return model;
    }
}
