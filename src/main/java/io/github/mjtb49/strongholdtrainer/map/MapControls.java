package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.options.KeyBinding;
import net.minecraft.client.util.math.MatrixStack;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.Collections;

public final class MapControls {
    private static final String CATEGORY = "key.categories.strongholdtrainer.map";
    static final KeyBinding OPEN = key("open", GLFW.GLFW_KEY_M);
    static final KeyBinding TOGGLE = key("toggle", GLFW.GLFW_KEY_N);
    static final KeyBinding EXPAND = key("expand", GLFW.GLFW_KEY_K);

    static final KeyBinding REPORT = key("report", GLFW.GLFW_KEY_UNKNOWN);
    static final KeyBinding SIGHT = key("sight", GLFW.GLFW_KEY_J);
    static final KeyBinding TUNE = key("tune", GLFW.GLFW_KEY_RIGHT_BRACKET);

    private static KeyBinding key(String name, int code) {
        return new KeyBinding("key.strongholdtrainer.map." + name, code, CATEGORY);
    }

    public static KeyBinding[] register(KeyBinding[] keys) {
        for (KeyBinding key : keys) if (key == OPEN) return keys;
        // Minecraft 1.16.1 sorts bindings by category before comparing their translated names.
        var order = KeyBinding.categoryOrderMap;
        order.putIfAbsent(CATEGORY, Collections.max(order.values()) + 1);
        KeyBinding[] added = Arrays.copyOf(keys, keys.length + 6);
        added[keys.length] = OPEN;
        added[keys.length + 1] = TOGGLE;
        added[keys.length + 2] = EXPAND;
        added[keys.length + 3] = SIGHT;
        added[keys.length + 4] = TUNE;
        added[keys.length + 5] = REPORT;
        return added;
    }

    static boolean available() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world != null && mc.player != null && MapRun.active != null
                && OptionTracker.getBoolean(OptionTracker.Option.HINTS);
    }

    public static void input() {
        MinecraftClient mc = MinecraftClient.getInstance();
        while (REPORT.wasPressed()) if (mc.currentScreen == null && available()) SightTuner.report();
        while (SIGHT.wasPressed()) if (mc.currentScreen == null) SightTuner.toggle();
        while (TUNE.wasPressed()) if (mc.currentScreen == null) SightTuner.open();
        while (TOGGLE.wasPressed()) {
            if (mc.currentScreen == null && OptionTracker.getBoolean(OptionTracker.Option.HINTS)) {
                MapSettings s = MapSettings.INSTANCE;
                s.enabled = !s.enabled;
                s.save();
            }
        }
        while (OPEN.wasPressed()) {
            if (mc.currentScreen == null && available()) mc.openScreen(new FloorMapScreen());
        }
    }

    public static boolean sightVisible() { return SightTuner.showing(); }

    public static void hud(MatrixStack matrices) {
        MinecraftClient mc = MinecraftClient.getInstance();
        SightTuner.hud(matrices);
        if (SightTuner.showing()) return;
        if (!available() || mc.options.hudHidden || mc.currentScreen instanceof FloorMapScreen
                || mc.currentScreen instanceof ChatScreen || mc.currentScreen instanceof MapSettingsScreen) return;
        MapSettings s = MapSettings.INSTANCE;
        if (mc.options.debugEnabled && !s.debug) return;
        boolean expanded = EXPAND.isPressed() && mc.currentScreen == null;
        if (!s.enabled && !expanded) return;
        var area = s.area(mc.getWindow().getScaledWidth(), mc.getWindow().getScaledHeight(), expanded);
        MapRenderer.mini(matrices, area);
    }
}
