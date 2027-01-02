package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.eyeinside.Pipeline;
import net.minecraft.client.util.math.MatrixStack;

import static io.github.mjtb49.strongholdtrainer.map.MapRenderer.*;
import static io.github.mjtb49.strongholdtrainer.map.MapScreen.tr;

/** The examples use the same glyphs and palette as the live map. */
final class MapLegend {
    static final int WIDTH = 206;
    private static final int GOLD = 0xffffaa00;
    private static final int ROWS = 20;

    static void draw(MatrixStack matrices, int x, int y, int height) {
        try (var c = new MapCanvas(matrices, x, y, WIDTH, height, 0, 0, 1, 0, 0xff202832)) {
            int step = Math.min(16, height / ROWS);
            double font = Math.min(1, (step - .25) / 11.);
            int gap = Math.min(10, (height - ROWS * step) / 3);
            int row = y + step / 2 + gap;
            int icon = x + 23, label = x + 46;
            boolean nativeMode = Pipeline.current() == Pipeline.NATIVE;
            c.caption(tr("legend.numbers"), x + 8, row - 4, GOLD);
            row += step;
            String sample = nativeMode ? "0.30" : "30.0%";
            c.label(sample, icon, row, font, WHITE, false);
            c.caption(tr(nativeMode ? "legend.weight" : "legend.door"), label, row - 4, WHITE);
            row += step;
            c.label("12.0%", icon, row, font, ICE, false);
            c.caption(tr(nativeMode ? "legend.eye" : "legend.frontier"), label, row - 4, WHITE);
            row += step;
            c.label(tr("side", "5.8%"), icon, row, Math.min(font, .8), AMBER, false);
            c.caption(tr("legend.side"), label, row - 4, WHITE);
            row += step;
            c.label(sample, icon, row, .75, WHITE, false);
            c.caption(tr("legend.small"), label, row - 4, WHITE);
            row += step;
            c.label(sample, icon, row, font, WHITE, false, false, true);
            c.caption(tr("legend.predicted"), label, row - 4, WHITE);
            row += step;
            c.label(sample, icon, row, font, WHITE, false, true, false);
            c.caption(tr("legend.truth"), label, row - 4, WHITE);

            row += step + gap;
            c.caption(tr("legend.arrows"), x + 8, row - 4, GOLD);
            row += step;
            c.arrow(icon, row, .75, 5, PLAYER);
            c.caption(tr("legend.player"), label, row - 4, WHITE);
            row += step;
            c.arrow(icon, row, -.6, 4, NORTH);
            c.caption(tr("legend.north"), label, row - 4, WHITE);
            row += step;
            flight(c, icon, row, false, RoomSymbols.HIGH);
            c.caption(tr("legend.up"), label, row - 4, WHITE);
            row += step;
            flight(c, icon, row, true, RoomSymbols.LOW);
            c.caption(tr("legend.down"), label, row - 4, WHITE);
            row += step;
            for (int i = -1; i <= 1; i++) {
                c.rect(icon + i * 6 - 2, row - 3, 4, 1, WHITE);
                c.rect(icon + i * 6 - 2, row + 2, 4, 1, WHITE);
            }
            c.caption(tr("legend.underpass"), label, row - 4, WHITE);

            row += step + gap;
            c.caption(tr("legend.rooms"), x + 8, row - 4, GOLD);
            row += step;
            pair(c, row, START, "start", PORTAL, "portal");
            row += step;
            pair(c, row, CURRENT, "current", ADJACENT, "neighbor");
            row += step;
            c.circle(x + 15, row, 4, 1.2, UNKNOWN, false);
            c.caption(tr("legend.unknown"), x + 26, row - 4, WHITE);
            c.circle(x + 107, row, 4, 1.2, UNKNOWN, true);
            c.caption(tr("legend.possible"), x + 118, row - 4, WHITE);
            row += step;
            c.rect(x + 10, row - 1, 10, 3, WHITE);
            c.caption(tr("legend.hidden"), x + 26, row - 4, WHITE);
            c.circle(x + 107, row, 4, 1.2, UNKNOWN, false);
            c.circle(x + 107, row, 1.6, 2, AMBER, false);
            c.caption(tr("legend.dot"), x + 118, row - 4, WHITE);
            row += step;
            pair(c, row, CHEST, "chest", SPAWNER, "spawner");
            row += step;
            c.line(icon - 10, row + 1, icon + 10, row - 1, 1, TRAIL);
            c.caption(tr("legend.trail"), label, row - 4, WHITE);
        }
    }

    private static void flight(MapCanvas c, int x, int y, boolean descends, int color) {
        RoomSymbols.flight((u, v, w, d, tint) -> c.rect(x + v, y + u * 3, d, w * 3, tint),
                0, -10, 20, 5, descends, color, color);
    }

    private static void pair(MapCanvas c, int y, int left, String a, int right, String b) {
        c.rect(c.left + 10, y - 4, 10, 8, left);
        c.caption(tr("legend." + a), c.left + 26, y - 4, WHITE);
        c.rect(c.left + 102, y - 4, 10, 8, right);
        c.caption(tr("legend." + b), c.left + 118, y - 4, WHITE);
    }
}
