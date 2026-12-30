package io.github.mjtb49.strongholdtrainer.map;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/** Shared switches and hints for the map toolbar, sidebar and options pages. */
abstract class MapScreen extends Screen {
    final MapSettings settings = MapSettings.INSTANCE;
    private String hint;
    private int hintTop;

    MapScreen(String titleKey) {
        super(new LiteralText(tr(titleKey)));
    }

    static String tr(String key, Object... args) {
        return I18n.translate("strongholdtrainer.map." + key, args);
    }

    static Text toggle(String key, boolean enabled) {
        return new LiteralText(tr(key) + ": ").append(new LiteralText(enabled ? "ON" : "OFF")
                .formatted(enabled ? Formatting.GREEN : Formatting.RED));
    }

    static String toggleHint(String key, boolean initial) {
        return tr(key + ".tip") + "\n" + tr("default", initial ? "ON" : "OFF");
    }

    ButtonWidget button(int x, int y, int w, Text label, String tip, Runnable click) {
        // Draw the tooltip after all widgets, including on top of the next column.
        return addButton(new ButtonWidget(x, y, w, 20, label, b -> click.run(),
                (b, matrices, mx, my) -> {
                    hint = tip;
                    hintTop = y;
                }));
    }

    void layer(int x, int y, int w, MapSettings.Layer layer) {
        button(x, y, w, toggle(layer.key, settings.layers.contains(layer)),
                toggleHint(layer.key, layer.initial), () -> {
                    settings.toggle(layer);
                    rebuild();
                });
    }

    void rebuild() { init(client, width, height); }

    void showHint(MatrixStack matrices, String text, int mx, int top, int bottom) {
        // Keep the target visible. Vanilla offsets the supplied anchor by (+12, -12).
        var lines = textRenderer.wrapLines(new LiteralText(text), Math.min(220, width - 24));
        int w = lines.stream().mapToInt(textRenderer::getWidth).max().orElse(0);
        int h = lines.size() * 10;
        int x = mx + 12;
        if (x + w > width - 8) x = Math.max(8, mx - w - 16);
        int y = bottom + 7;
        if (y + h > height - 8) y = Math.max(8, top - h - 7);
        renderTooltip(matrices, lines, x - 12, y + 12);
    }

    @Override public void render(MatrixStack matrices, int mx, int my, float delta) {
        hint = null;
        super.render(matrices, mx, my, delta);
        if (hint != null) showHint(matrices, hint, mx, hintTop, hintTop + 20);
    }
}
