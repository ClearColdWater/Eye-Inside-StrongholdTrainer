package io.github.mjtb49.strongholdtrainer.util;

import com.google.gson.*;
import io.github.mjtb49.strongholdtrainer.ml.StrongholdMachineLearning;
import net.fabricmc.loader.api.FabricLoader;

import java.io.*;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

public class OptionTracker {

    public enum Option {
        TRACE("trace", true, "Player Trace", "When hints are on, the trace shows the path you took."),
        HINTS("hints", true, "Hints", "Shows outlines and text around/in exits with perfect travel and ML output."),
        DOOR_LABELS("doorLabels", false, "Door Labels", "When hints are on, shows labels for hints."),
        ALLOW_SCUFFED("allowScuffed", true, "Allow Scuffed", "Allows caves, ravines, etc. to intersect strongholds."),
        CUSTOM_INVENTORY("customInventory", false, "Custom Inventory", "Clears and loads a custom inventory (set with /inventory save) before each run."),
        FILL_PORTAL("fillPortal", false, "Fill Portal", "Fills the end portal. Turn off for pie-ray.\nTip: the end portal will take you to a new stronghold."),
        PRE19_MODE("oldMode", false, "Pre-1.9 Mode", "When enabled, a run won't end until you've entered a chest corridor and a library."),
        PIPELINE("pipeline", new JsonPrimitive("eye_inside"), "ML Pipeline", "The ML pipeline used for hints and analysis."),
        MODEL("model", new JsonPrimitive(StrongholdMachineLearning.DEFAULT_MODEL), "Loaded Model", "The machine learning model used in hints and analysis."),
        EYE_INSIDE_ENVIRONMENT("eye_inside_environment", new JsonPrimitive("short_sighted"), "Environment", "The Eye Inside environment."),
        EYE_BELIEF_MODEL("eye_belief_model", new JsonPrimitive("eye_belief"), "Eye Belief", "The Eye Belief sampler used by Eye Inside."),
        EYE_PAUSED("eyeSamplingPaused", false, "Pause Sampling", "Finish the current run and pause further repetitions. Each new observation still gets one run."),
        EYE_STANDARD_ERROR("eyeStandardError", true, "Standard Error", "Show the estimated standard error beside each door probability during repeated sampling."),
        EYE_DOOR_ESS("eyeDoorEss", true, "Door ESS / Run", "Show the equivalent sample size per run for each individual door probability."),
        EYE_EVIDENCE_ESS("eyeEvidenceEss", true, "Evidence ESS / Run", "Show the equivalent sample size per run estimated from the variation in evidence."),
        EYE_SAMPLING_DETAILS("eyeSamplingDetails", false, "Sampling Details", "Show the core and particle counts from the latest completed run, including automatic choices."),
        GROUND_TRUTH("groundTruth", true, "Ground Truth", "Shows the door that leads to the portal room."),
        PREDICTED("predicted", true, "Predicted", "Shows the door predicted by the active model."),
        ALLOW_WORMHOLES("allowWormholes", false, "Allow Wormholes", "When enabled, a jump to an unobserved non-frontier room is decomposed into consecutive ancestor action frontier steps. When disabled, such rooms are ignored and hints are hidden."),
        EYE_INSIDE_CONFIG("eyeInsideConfig", new JsonObject(), "Eye Inside Config", "Configuration for Eye Inside environments and models.");

        private static final HashMap<String, Option> strToOption = new HashMap<>();

        static {
            for (Option option : Option.values()) {
                strToOption.put(option.id, option);
            }
        }

        public final String tooltip;

        public final String id;
        public final JsonElement defaultValue;
        public final String label;
        Option(String id, boolean defaultValue, String s, String tooltip) {
            this(id, new JsonPrimitive(defaultValue), s, tooltip);
        }

        Option(String id, JsonElement defaultValue, String s, String tooltip) {
            this.id = id;
            this.defaultValue = defaultValue;
            this.label = s;
            this.tooltip = tooltip;
        }

        public static Option getOption(String str) {
            return strToOption.get(str);
        }
    }

    private static final Path OPTIONS_PATH = FabricLoader.getInstance().getGameDir().resolve("strongholdOptions.json");

    private static final JsonParser parser = new JsonParser();
    private static final Gson gson = new Gson();

    private static final Map<Option, JsonElement> OPTIONS = new EnumMap<>(Option.class);
    private static boolean initialized;

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        if (!OPTIONS_PATH.toFile().isFile()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(OPTIONS_PATH.toFile()))) {
            JsonObject obj = parser.parse(br).getAsJsonObject();
            for(Map.Entry<String, JsonElement> entry : obj.entrySet()){
                Option option = Option.getOption(entry.getKey());
                if(option == null){
                    continue;
                }
                OPTIONS.put(option, entry.getValue());
            }
        } catch (IOException | JsonParseException | IllegalStateException e) {
            e.printStackTrace();
        }
    }

    public static synchronized void writeOptions() {
        JsonObject obj = new JsonObject();
        for(Map.Entry<Option, JsonElement> option : OPTIONS.entrySet()){
            if(!option.getKey().defaultValue.equals(option.getValue())){
                obj.add(option.getKey().id, option.getValue());
            }
        }
        try {
            BufferedWriter bw = new BufferedWriter(new FileWriter(String.valueOf(OPTIONS_PATH)));
            gson.toJson(obj, bw);
            bw.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static synchronized void setOption(Option optionID, JsonElement value){
        if(optionID.defaultValue.equals(value)){
            OPTIONS.remove(optionID);
        }
        else {
            OPTIONS.put(optionID, value);
        }
    }

    public static synchronized JsonElement getOption(Option optionID){
        if(OPTIONS.containsKey(optionID)){
            return OPTIONS.get(optionID);
        }
        return optionID.defaultValue;
    }

    public static boolean getBoolean(Option optionID){
        return getOption(optionID).getAsBoolean();
    }

    public static String getString(Option optionID){
        return getOption(optionID).getAsString();
    }
}
