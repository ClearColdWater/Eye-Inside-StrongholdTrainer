package io.github.mjtb49.strongholdtrainer.map;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ScreenTexts;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;

public final class MapSettingsScreen extends MapScreen {
    private final Screen parent;
    private boolean edit, layers, dragging, sizing;
    private double grabX, grabY;
    private int originX, originY;

    public MapSettingsScreen(Screen parent) {
        super("settings");
        this.parent = parent;
    }

    private int first, second;

    private void adjust(int x, int y, String key, long value, int min, int max, int step,
                        java.util.function.IntConsumer update) {
        String tip = tr(key + ".tip", MapControls.EXPAND.getBoundKeyLocalizedText().getString());
        button(x, y, 20, new LiteralText("-"), tip, () -> {
            update.accept(Math.max(min, (int) value - step));
            rebuild();
        }).active = value > min;
        button(x + 22, y, 106, new LiteralText(tr(key, value)), tip, () -> {}).active = false;
        button(x + 130, y, 20, new LiteralText("+"), tip, () -> {
            update.accept(Math.min(max, (int) value + step));
            rebuild();
        }).active = value < max;
    }

    private void option(int x, int y, String key, boolean value, String tip, Runnable action) {
        button(x, y, 150, toggle(key, value), tip, () -> {
            action.run();
            rebuild();
        });
    }

    @Override protected void init() {
        if (edit) return;
        int x = width / 2 - 155, right = x + 160;
        int gap = Math.max(10, Math.min(20, (height - 208) / 3));
        first = Math.max(42, (height - 196) / 2 + 18);
        second = first + 44 + gap + 14;
        int footer = second + 44 + gap;
        if (layers) {
            int i = 0;
            for (MapSettings.Layer layer : MapSettings.Layer.values()) {
                if (layer == MapSettings.Layer.STAIRS) {
                    layer(x, footer, 310, layer);
                    continue;
                }
                int y = (i < 4 ? first : second) + 24 * (i % 4 / 2);
                layer(i % 2 == 0 ? x : right, y, 150, layer);
                i++;
            }
            footer += 20 + gap;
        } else {
            option(x, first, "enabled", settings.enabled, tr("enabled.tip",
                    MapControls.TOGGLE.getBoundKeyLocalizedText().getString(),
                    MapControls.EXPAND.getBoundKeyLocalizedText().getString()), () -> settings.enabled = !settings.enabled);
            option(right, first, "debug", settings.debug, toggleHint("debug", true), () -> settings.debug = !settings.debug);
            option(x, first + 24, "rotate", settings.rotate, toggleHint("rotate", MapSettings.DEFAULT_ROTATE), () -> settings.rotate = !settings.rotate);
            button(right, first + 24, 150, new LiteralText(tr("edit")), tr("edit.tip"), () -> {
                edit = true;
                rebuild();
            });
            adjust(x, second, "blocks", settings.blocks, 16, 96, 4, n -> settings.blocks = n);
            adjust(right, second, "size", Math.round(settings.size * 100), 12, 45, 1, n -> settings.size = n / 100.);
            adjust(x, second + 24, "opacity", Math.round(settings.opacity * 100), 0, 100, 10, n -> settings.opacity = n / 100.);
            adjust(right, second + 24, "font", Math.round(settings.font * 100), 60, 150, 10, n -> settings.font = n / 100.);
            button(x, footer, 150, new LiteralText(tr("layers") + "..."), tr("layers.tip"), () -> {
                layers = true;
                rebuild();
            });
            button(right, footer, 150, new LiteralText(tr("reset")), tr("reset.tip"), () -> {
                settings.resetLayout();
                rebuild();
            });
            footer += 20 + gap;
        }
        button(width / 2 - 100, footer, 200, ScreenTexts.DONE, tr("done.tip"), this::onClose);
    }

    @Override public void onClose() {
        settings.save();
        if (edit || layers) {
            edit = layers = dragging = false;
            rebuild();
        } else client.openScreen(parent);
    }

    @Override public boolean isPauseScreen() { return !(parent instanceof FloorMapScreen); }

    @Override public void render(MatrixStack matrices, int mx, int my, float delta) {
        if (!edit) {
            renderBackground(matrices);
            drawCenteredString(matrices, textRenderer, tr(layers ? "layers" : "settings"), width / 2, first - 35, -1);
            drawCenteredString(matrices, textRenderer, tr(layers ? "route" : "display"), width / 2, first - 13, 0xffaa00);
            drawCenteredString(matrices, textRenderer, tr(layers ? "details" : "appearance"), width / 2, second - 13, 0xffaa00);
            super.render(matrices, mx, my, delta);
            return;
        }
        var area = settings.area(width, height, false);
        int x = area.x(), y = area.y(), size = area.side();
        if (MapControls.available()) MapRenderer.mini(matrices, area);
        else fill(matrices, x, y, x + size, y + size, 0xbc10151c);
        int color = dragging ? 0xfff7cf68 : 0xff8cefe3;
        fill(matrices, x, y, x + size, y + 1, color);
        fill(matrices, x, y, x + 1, y + size, color);
        fill(matrices, x, y + size - 1, x + size, y + size, color);
        fill(matrices, x + size - 1, y, x + size, y + size, color);
        fill(matrices, x + size - 6, y + size - 6, x + size, y + size, color);
        int row = y + size > height - 30 ? 8 : height - 24;
        String help = tr("edit.hint");
        int half = textRenderer.getWidth(help) / 2 + 6;
        fill(matrices, width / 2 - half, row - 4, width / 2 + half, row + 12, 0xdc10151c);
        drawCenteredString(matrices, textRenderer, help, width / 2, row, -1);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (!edit || button != 0) return super.mouseClicked(mx, my, button);
        var a = settings.area(width, height, false);
        originX = a.x();
        originY = a.y();
        grabX = mx - originX;
        grabY = my - originY;
        if (grabX < 0 || grabY < 0 || grabX > a.side() || grabY > a.side()) return false;
        sizing = grabX >= a.side() - 7 || grabY >= a.side() - 7;
        dragging = true;
        return true;
    }

    private static double snap(double value, int extent, int side) {
        if (value <= 9) return 0;
        if (value + side >= extent - 9) return 1;
        return value / extent;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!edit || !dragging) return super.mouseDragged(mx, my, button, dx, dy);
        var a = settings.area(width, height, false);
        if (sizing) {
            settings.size = Math.max(.12, Math.min(.45, Math.max(mx - originX, my - originY) / height));
        } else {
            settings.left = snap(mx - grabX, width, a.side());
            settings.top = snap(my - grabY, height, a.side());
        }
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (dragging) {
            dragging = false;
            settings.save();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }
}
