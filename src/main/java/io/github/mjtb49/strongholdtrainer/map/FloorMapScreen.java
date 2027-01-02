package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.eyeinside.BeliefDigest;
import io.github.mjtb49.strongholdtrainer.eyeinside.Pipeline;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.LiteralText;
import net.minecraft.util.Util;

import java.util.List;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;

final class FloorMapScreen extends MapScreen {
    private static final int BAR = 28, LAYERS_WIDTH = 158;
    private enum Panel { NONE, LAYERS, LEGEND }
    private Panel panel = Panel.NONE;
    private MapRun run;
    private boolean follow = true, slice, fit = true, dragging;
    private int initialMouseX = -1, initialMouseY = -1;
    private boolean hovered, tabs;
    private double x, z, zoom = 1, downX, downY;
    private long lastClick;
    private int level;
    private ButtonWidget followButton;

    FloorMapScreen() { super("title"); }

    private int mapWidth() {
        return width - switch (panel) {
            case NONE -> 0;
            case LAYERS -> LAYERS_WIDTH;
            case LEGEND -> MapLegend.WIDTH;
        };
    }
    private boolean overMap(double mx, double my) {
        return mx >= 0 && mx < mapWidth() && my >= BAR && my < height - BAR;
    }

    private void panel(Panel next) {
        panel = panel == next ? Panel.NONE : next;
        rebuild();
    }

    private void layers(int h) {
        int step = h >= 266 ? 24 : Math.min(24, (h - 4) / MapSettings.Layer.values().length);
        int extra = h >= 266 ? 26 : Math.min(10, h - step * MapSettings.Layer.values().length - 2);
        int y = BAR + (h >= 266 ? 23 : 1);
        int i = 0;
        for (MapSettings.Layer layer : MapSettings.Layer.values()) {
            if (i++ == 4) y += extra;
            layer(mapWidth() + 4, y, LAYERS_WIDTH - 8, layer);
            y += step;
        }
    }

    @Override protected void init() {
        run = MapRun.active;
        initialMouseX = initialMouseY = -1;
        if (run == null) return;
        boolean compact = width < 380;
        String mode = switch (run.mode) {
            case EXPLORATION -> "exploration";
            case FOG -> "fog";
            case FULL -> "full";
        };
        button(4, 4, compact ? 82 : 100, new LiteralText(tr(mode) + " >"), tr("mode.tip"), () -> {
            run.mode = Mode.values()[(run.mode.ordinal() + 1) % Mode.values().length];
            fit = true;
            follow = true;
            rebuild();
        });
        button(compact ? 89 : 108, 4, compact ? 55 : 66,
                new LiteralText(tr("layers.short") + (panel == Panel.LAYERS ? " <" : " >")),
                tr("layers.tip"), () -> panel(Panel.LAYERS));
        button(compact ? 147 : 178, 4, compact ? 56 : 66,
                new LiteralText(tr("legend") + (panel == Panel.LEGEND ? " <" : " >")),
                tr("legend.tip"), () -> panel(Panel.LEGEND));
        button(width - (compact ? 108 : 126), 4, compact ? 56 : 68, new LiteralText(tr("options")),
                tr("settings.tip"), () -> client.openScreen(new MapSettingsScreen(this)));
        button(width - (compact ? 49 : 54), 4, compact ? 45 : 50, new LiteralText(tr("close")),
                tr("close.tip", MapControls.OPEN.getBoundKeyLocalizedText().getString()), this::onClose);
        if (panel == Panel.LAYERS) layers(height - 2 * BAR);
        tabs = width >= 530 && run.mode != Mode.FULL && Pipeline.current() == Pipeline.EYE_INSIDE;
        if (tabs) {
            int left = (width + 118 - 150) / 2;
            boolean frontiers = settings.layers.contains(MapSettings.Layer.FRONTIERS);
            boolean doors = settings.layers.contains(MapSettings.Layer.DOORS);
            button(left, 4, 84, new LiteralText(tr("tab.frontiers")), tr("layer.frontiers.tip"),
                    () -> selectNumbers(true)).active = !frontiers;
            button(left + 85, 4, 65, new LiteralText(tr("tab.exits")), tr("layer.doors.tip"),
                    () -> selectNumbers(false)).active = frontiers || !doors;
        }

        int y = height - 24;
        button(5, y, 20, new LiteralText("-"), tr("lower.tip"), () -> adjust(-1));
        button(72, y, 20, new LiteralText("+"), tr("raise.tip"), () -> adjust(1));
        followButton = button(96, y, 82, toggle("follow", follow), tr("follow.tip"), () -> {
            follow = !follow;
            rebuild();
        });
        button(182, y, 73, toggle("slice", slice), tr("slice.tip"), () -> {
            slice = !slice;
            rebuild();
        });
        button(width - 55, y, 50, new LiteralText(tr("fit")), tr("fit.tip"), () -> fit = true);
    }

    private void selectNumbers(boolean frontiers) {
        settings.showFrontiers(frontiers);
        rebuild();
    }

    private void adjust(int delta) {
        Layout layout = run.frame().layout();
        if (layout.rooms().isEmpty()) return;
        follow = false;
        followButton.setMessage(toggle("follow", false));
        level = Math.max(layout.minY(), Math.min(layout.maxY(), level + delta));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        if (!MapControls.available() || MapRun.active != run) onClose();
    }

    @Override public void render(MatrixStack matrices, int mx, int my, float delta) {
        if (!MapControls.available() || MapRun.active != run || run == null) return;
        var frame = run.frame();
        Layout layout = frame.layout();
        int w = mapWidth(), h = height - 2 * BAR;
        if (follow) level = MapRenderer.followY(frame);
        if (fit && !layout.rooms().isEmpty()) {
            x = (layout.minX() + layout.maxX()) * .5;
            z = (layout.minZ() + layout.maxZ()) * .5;
            zoom = Math.min(15, Math.min(w / (layout.maxX() - layout.minX() + 6.),
                    h / (layout.maxZ() - layout.minZ() + 6.)));
        }
        fill(matrices, 0, 0, width, height, 0xff202832);
        List<String> tooltip;
        try (var canvas = new MapCanvas(matrices, 0, BAR, w, h, x, z, zoom, 0, 0xff10151c)) {
            tooltip = new MapRenderer(canvas, run, frame, level, slice, mx, my, false, 0).draw();
        }
        if (layout.rooms().isEmpty()) {
            drawCenteredString(matrices, textRenderer, tr("waiting"), w / 2, height / 2, 0xffc9d4df);
        }
        if (panel == Panel.LEGEND) MapLegend.draw(matrices, w, BAR, h);
        if (panel == Panel.LAYERS && h >= 266) {
            drawCenteredString(matrices, textRenderer, tr("route"), w + LAYERS_WIDTH / 2, BAR + 9, 0xffaa00);
            drawCenteredString(matrices, textRenderer, tr("details"), w + LAYERS_WIDTH / 2, BAR + 129, 0xffaa00);
        }
        drawCenteredString(matrices, textRenderer, "Y " + level, 48, height - 18, 0xffcceef3);
        String info = run.mode == Mode.FULL
                ? tr("summary", layout.rooms().size(), run.plan.portalPath.size() - 1) : tr("navigation");
        if (!tabs && textRenderer.getWidth(info) < width - 386)
            drawCenteredString(matrices, textRenderer, info, (width + 118) / 2, 10, 0xffcceef3);
        String hint = tr("legend.hint");
        if (frame.digest() != null && run.mode != Mode.FOG && settings.layers.contains(MapSettings.Layer.FRONTIERS)) {
            var totals = frame.digest().partition(frame.frontiers());
            if (totals != null) {
                String a = tr("summary.frontiers", frame.frontiers().size(), BeliefDigest.percent(totals.leaves()));
                String b = tr("summary.sides", BeliefDigest.percent(totals.sides()));
                int span = textRenderer.getWidth(a) + 12 + textRenderer.getWidth(b);
                if (span < width - 326) {
                    int left = (width + 200 - span) / 2;
                    drawStringWithShadow(matrices, textRenderer, a, left, height - 18, MapRenderer.ICE);
                    drawStringWithShadow(matrices, textRenderer, b, left + textRenderer.getWidth(a) + 12,
                            height - 18, MapRenderer.AMBER);
                    hint = "";
                }
            }
        }
        if (frame.digest() != null && !settings.layers.contains(MapSettings.Layer.FRONTIERS)
                && settings.layers.contains(MapSettings.Layer.DOORS)) {
            int count = 0;
            double total = 0;
            for (Exit exit : layout.doors()) {
                Door d = exit.door();
                if (!d.touches(frame.current())) continue;
                var value = d.child() == frame.current() ? frame.digest().backtrack(d.child())
                        : frame.digest().forward(d.child());
                if (value == null) { count = 0; break; }
                count++;
                total += value.probability;
            }
            if (count > 0) hint = tr("summary.exits", count, BeliefDigest.percent(total));
        }
        if (!hint.isEmpty() && textRenderer.getWidth(hint) < width - 326)
            drawCenteredString(matrices, textRenderer, hint, (width + 200) / 2, height - 18, 0xffcceef3);
        super.render(matrices, mx, my, delta);
        if (initialMouseX == -1) {
            initialMouseX = mx;
            initialMouseY = my;
        }
        hovered = !tooltip.isEmpty();
        if (overMap(mx, my) && hovered && !dragging && (mx != initialMouseX || my != initialMouseY))
            showHint(matrices, String.join("\n", tooltip), mx, my - 8, my + 8);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (MapControls.OPEN.matchesKey(key, scan)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public boolean mouseScrolled(double mx, double my, double amount) {
        if (!overMap(mx, my) || amount == 0 || run == null) return false;
        if (hasShiftDown()) {
            adjust(amount > 0 ? 1 : -1);
        } else {
            fit = false;
            double old = zoom;
            zoom = Math.min(50, Math.max(.25, zoom * Math.pow(1.2, amount)));
            x += (mx - mapWidth() * .5) * (1 / old - 1 / zoom);
            z += (my - height * .5) * (1 / old - 1 / zoom);
        }
        return true;
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (MapControls.OPEN.matchesMouse(button)) {
            onClose();
            return true;
        }
        if (button != 0 || !overMap(mx, my)) return super.mouseClicked(mx, my, button);
        long now = Util.getMeasuringTimeMs();
        if (!hovered && now - lastClick < 300 && Math.hypot(mx - downX, my - downY) < 4 && client.player != null) {
            x = client.player.getX();
            z = client.player.getZ();
            fit = false;
            lastClick = 0;
        } else lastClick = now;
        downX = mx;
        downY = my;
        dragging = true;
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!dragging || button != 0) return super.mouseDragged(mx, my, button, dx, dy);
        fit = false;
        x -= dx / zoom;
        z -= dy / zoom;
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        dragging = false;
        return super.mouseReleased(mx, my, button);
    }
}
