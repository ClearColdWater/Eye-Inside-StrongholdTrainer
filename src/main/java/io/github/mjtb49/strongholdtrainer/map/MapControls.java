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

    private static KeyBinding key(String name, int code) {
        return new KeyBinding("key.strongholdtrainer.map." + name, code, CATEGORY);
    }

    public static KeyBinding[] register(KeyBinding[] keys) {
        for (KeyBinding key : keys) if (key == OPEN) return keys;
        // Minecraft 1.16.1 sorts bindings by category before comparing their translated names.
        var order = KeyBinding.categoryOrderMap;
        order.putIfAbsent(CATEGORY, Collections.max(order.values()) + 1);
        KeyBinding[] added = Arrays.copyOf(keys, keys.length + 3);
        added[keys.length] = OPEN;
        added[keys.length + 1] = TOGGLE;
        added[keys.length + 2] = EXPAND;
        return added;
    }

    static boolean available() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc.world != null && mc.player != null && MapRun.active != null
                && OptionTracker.getBoolean(OptionTracker.Option.HINTS);
    }

    public static void input() {
        MinecraftClient mc = MinecraftClient.getInstance();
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

    public static void hud(MatrixStack matrices) {
        MinecraftClient mc = MinecraftClient.getInstance();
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
