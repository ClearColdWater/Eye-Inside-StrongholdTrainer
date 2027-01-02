package io.github.mjtb49.strongholdtrainer.map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;

import java.util.EnumSet;
import java.util.Locale;

final class MapSettings {
    static final double DEFAULT_SIZE = .35;
    static final double DEFAULT_TOP = .15;
    static final int DEFAULT_BLOCKS = 48;
    static final boolean DEFAULT_ROTATE = true;

    enum Layer {
        DOORS(true), FRONTIERS(true), PREDICTED(true), TRUTH(false),
        TRACE(true), CHUNKS(false), TYPE(false), DEPTH(false), STAIRS(true);

        final String key;
        final boolean initial;
        Layer(boolean initial) {
            this.key = "layer." + name().toLowerCase(Locale.ROOT);
            this.initial = initial;
        }
    }

    static final MapSettings INSTANCE = new MapSettings();
    final EnumSet<Layer> layers = EnumSet.noneOf(Layer.class);
    boolean enabled, rotate, debug;
    double left, top, size, opacity, font;
    int blocks;

    private MapSettings() {
        JsonElement saved = OptionTracker.getOption(OptionTracker.Option.FLOOR_MAP);
        JsonObject data = saved.isJsonObject() ? saved.getAsJsonObject() : new JsonObject();
        enabled = flag(data, "enabled", true);
        rotate = flag(data, "rotate", DEFAULT_ROTATE);
        debug = flag(data, "debug", true);
        left = number(data, "left", 1, 0, 1);
        top = number(data, "top", DEFAULT_TOP, 0, 1);
        size = number(data, "size", DEFAULT_SIZE, .12, .45);
        opacity = number(data, "opacity", .8, 0, 1);
        font = number(data, "font", 1, .6, 1.5);
        blocks = (int) number(data, "blocks", DEFAULT_BLOCKS, 16, 96);
        // Upgrade only a complete match for an earlier default layout.
        boolean oldSize = !data.has("layoutVersion") ? size == .20
                : new com.google.gson.JsonPrimitive(2).equals(data.get("layoutVersion")) && size == .25;
        if (oldSize && left == 1 && top == DEFAULT_TOP && blocks == 32 && !rotate) {
            size = DEFAULT_SIZE;
            blocks = DEFAULT_BLOCKS;
            rotate = DEFAULT_ROTATE;
        }
        for (Layer layer : Layer.values()) {
            if (flag(data, layer.name(), layer.initial)) layers.add(layer);
        }
    }

    private static boolean flag(JsonObject data, String key, boolean fallback) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                ? value.getAsBoolean() : fallback;
    }

    private static double number(JsonObject data, String key, double fallback, double min, double max) {
        JsonElement value = data.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double n = value.getAsDouble();
        return Double.isFinite(n) ? Math.max(min, Math.min(max, n)) : fallback;
    }

    void save() {
        JsonObject data = new JsonObject();
        data.addProperty("layoutVersion", 3);
        data.addProperty("enabled", enabled);
        data.addProperty("rotate", rotate);
        data.addProperty("debug", debug);
        data.addProperty("left", left);
        data.addProperty("top", top);
        data.addProperty("size", size);
        data.addProperty("opacity", opacity);
        data.addProperty("font", font);
        data.addProperty("blocks", blocks);
        for (Layer layer : Layer.values()) data.addProperty(layer.name(), layers.contains(layer));
        OptionTracker.setOption(OptionTracker.Option.FLOOR_MAP, data);
        OptionTracker.writeOptions();
    }

    void resetLayout() {
        left = 1;
        top = DEFAULT_TOP;
        size = DEFAULT_SIZE;
        blocks = DEFAULT_BLOCKS;
    }

    void showFrontiers(boolean enabled) {
        layers.add(Layer.DOORS);
        if (enabled) layers.add(Layer.FRONTIERS);
        else layers.remove(Layer.FRONTIERS);
        save();
    }

    void toggle(Layer layer) {
        if (!layers.remove(layer)) layers.add(layer);
        save();
    }

    record Area(int x, int y, int side, double span) {}

    Area area(int width, int height, boolean expanded) {
        int normal = Math.max(1, Math.min(Math.min(width, height) - 8, (int) Math.round(height * size)));
        int side = expanded ? Math.min(normal * 2, Math.min(width, height) - 8) : normal;
        // Keep the closest edges fixed when expanding, including after a window resize.
        int x = (int) Math.round(left * width) - (left > .5 ? side - normal : 0);
        int y = (int) Math.round(top * height) - (top + size / 2 > .5 ? side - normal : 0);
        return new Area(Math.max(4, Math.min(width - side - 4, x)),
                Math.max(4, Math.min(height - side - 4, y)), side, (double) blocks * side / normal);
    }

    static String nativeWeight(double value) {
        if (value == 0) return "0.00";
        return String.format(Locale.ROOT, value < .005 ? "%.2g" : "%.2f", value);
    }
}
