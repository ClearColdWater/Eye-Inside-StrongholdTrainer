package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.eyeinside.BeliefDigest;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSession.Disclosure;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

import java.util.*;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;
import static io.github.mjtb49.strongholdtrainer.map.MapSettings.Layer.*;
import static io.github.mjtb49.strongholdtrainer.map.MapSettings.probability;
import static io.github.mjtb49.strongholdtrainer.map.MapScreen.tr;

final class MapRenderer {
    private static final MapSettings settings = MapSettings.INSTANCE;
    static final int PLAYER = 0xffffef79, NORTH = 0xffff716b;
    static final int START = 0xed99551b, PORTAL = 0xed6525a4, CURRENT = 0xf025694c, ADJACENT = 0xe065592b;
    static final int UNKNOWN = 0xce225b68, CHEST = 0xffffa526, SPAWNER = 0xffff424d, TRAIL = 0xcaff70b8;
    static final int TRUTH_BAR = 0xff589dff, PREDICTED_BAR = 0xff50ff97;
    static final int ICE = 0xff76edf4, WHITE = 0xffeff5fc;
    private final MapCanvas c;
    private final MapRun run;
    private final MapRun.Frame frame;
    private final int level, mouseX, mouseY;
    private final boolean slice, mini;
    private final double rotation, font, traceWidth, pixelsPerBlock;
    private final List<String> hover = new ArrayList<>();
    private final List<NumberTag> values = new ArrayList<>();
    private final Map<Long, Double> alpha = new HashMap<>();
    private final List<Visible> visible = new ArrayList<>();
    private double nearest = Double.MAX_VALUE;
    private String arrowHint;

    private record NumberTag(double x, double y, boolean local, boolean doorValue, String text,
                             boolean truth, boolean predicted, double value, BeliefDigest.Estimate estimate,
                             Door door, boolean hidden) {}

    MapRenderer(MapCanvas c, MapRun run, MapRun.Frame frame, int level, boolean slice,
                int mouseX, int mouseY, boolean mini, double rotation) {
        this.c = c;
        this.run = run;
        this.frame = frame;
        this.level = level;
        this.slice = slice;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        this.mini = mini;
        this.rotation = rotation;
        double pixel = MinecraftClient.getInstance().getWindow().getScaleFactor();
        // Keep a thin continuous stroke as the GUI scale increases.
        traceWidth = (mini ? 1.15 : 1.45) / pixel;
        pixelsPerBlock = c.scale * pixel;
        font = settings.font * (mini ? Math.min(1, 1.5 / pixel) : 1);
    }

    static int followY(MapRun.Frame frame) {
        for (Visible v : frame.layout().rooms()) if (v.room().id() == frame.current() && v.elevationKnown()) return v.room().y();
        return (int) Math.floor(MinecraftClient.getInstance().player.getY());
    }

    static void mini(MatrixStack matrices, MapSettings.Area a) {
        MapRun run = MapRun.active;
        var player = MinecraftClient.getInstance().player;
        if (run == null || player == null) return;
        var frame = run.frame();
        double angle = settings.rotate ? -Math.toRadians(player.yaw + 180) : 0;
        try (var canvas = new MapCanvas(matrices, a.x(), a.y(), a.side(), a.side(),
                player.getX(), player.getZ(), a.side() / a.span(), angle, fade(0xff10151d, settings.opacity))) {
            new MapRenderer(canvas, run, frame, followY(frame), false, -1, -1, true, angle).draw();
            int x = a.x(), y = a.y(), s = a.side();
            int border = 0xca8496a0;
            canvas.rect(x, y, s, .6, border);
            canvas.rect(x, y + s - .6, s, .6, border);
            canvas.rect(x, y, .6, s, border);
            canvas.rect(x + s - .6, y, .6, s, border);
            if (settings.rotate) {
                double dx = Math.sin(angle), dy = -Math.cos(angle);
                double r = (s * .5 - 3) / Math.max(Math.abs(dx), Math.abs(dy));
                canvas.arrow(x + s * .5 + dx * r, y + s * .5 + dy * r, angle, 2.5, NORTH);
            }
        }
    }

    List<String> draw() {
        if (settings.layers.contains(CHUNKS)) grid();
        for (Visible v : frame.layout().rooms()) {
            Room r = v.room();
            double opacity = frame.layout().opacity(r, level, slice);
            if (opacity <= 0) continue;
            alpha.put(r.id(), opacity);
            if (c.visible(r.cx(), r.cz(), c.scale * Math.max(r.w(), r.d()))) visible.add(v);
        }
        visible.sort(Comparator.comparingDouble(v -> alpha.get(v.room().id())));
        for (Visible v : visible) room(v);
        if (settings.layers.contains(TRACE)) trace();
        doors();
        player();
        if (arrowHint != null) hover.add(arrowHint);
        // Nearby exits keep placement priority even when only frontier probabilities are enabled.
        values.sort(Comparator.comparing(NumberTag::local).reversed());
        for (NumberTag value : values) number(value);
        if (settings.layers.contains(TYPE) || settings.layers.contains(DEPTH)) {
            for (int i = visible.size() - 1; i >= 0; --i) label(visible.get(i));
        }
        if (settings.layers.contains(CHUNKS) && !mini && c.scale >= 3) gridLabels();
        return hover;
    }

    private static int fade(int color, double opacity) {
        return ((int) ((color >>> 24) * opacity) << 24) | (color & 0xffffff);
    }

    private void room(Visible visibleRoom) {
        Room r = visibleRoom.room();
        double a = alpha.get(r.id());
        boolean wall = visibleRoom.state() == Disclosure.HIDDEN;
        boolean masked = visibleRoom.state() == Disclosure.OBSCURED;
        int floor = visibleRoom.inferred() ? 0xda434764 : 0xd62b353f;
        if (visibleRoom.adjacent()) floor = ADJACENT;
        if (r.code().equals("SPI*")) floor = START;
        if (r.code().equals("POR")) floor = PORTAL;
        if (masked) floor = UNKNOWN;
        if (wall) floor = 0x6fffffff;
        boolean current = r.id() == frame.current();
        if (current && !r.code().equals("POR")) floor = CURRENT;
        c.block(r.x(), r.z(), r.w(), r.d(), fade(floor, a));
        if (!wall) {
            boolean portal = r.code().equals("POR");
            int border = fade(portal ? 0xffbe79ff : current ? 0xff74dfac :
                    visibleRoom.inferred() ? 0xffb1a3dd : 0xff87929a, portal ? Math.max(.55, a) : a);
            c.block(r.x(), r.z(), r.w(), 1, border);
            c.block(r.x(), r.z() + r.d() - 1, r.w(), 1, border);
            c.block(r.x(), r.z() + 1, 1, r.d() - 2, border);
            c.block(r.x() + r.w() - 1, r.z() + 1, 1, r.d() - 2, border);
            if (!masked) markers(visibleRoom, a);
        }
        if (!mini && a > .15 && r.contains(c.centerX + (mouseX - (c.left + c.right) * .5) / c.scale,
                                         c.centerZ + (mouseY - (c.top + c.bottom) * .5) / c.scale)) {
            hover.clear();
            hover.add(visibleRoom.elevationKnown() || wall || masked ? r.name() : tr("hover.unvisited"));
            if (r.depth() >= 0) {
                hover.add(visibleRoom.elevationKnown() ? tr("hover.room", r.depth(), r.facing(), r.y())
                        : tr("hover.preview", r.depth()));
                if (showStairs(visibleRoom))
                    hover.add(tr(r.code().equals("FIV") ? "hover.crossing" : "hover.stairs"));
                if (visibleRoom.inferred()) hover.add(tr("hover.inferred"));
            }
        }
    }

    private boolean showStairs(Visible v) {
        return settings.layers.contains(STAIRS) && v.showStairs() && pixelsPerBlock >= 1.5;
    }

    private void markers(Visible v, double a) {
        Room r = v.room();
        var marks = new RoomSymbols(r, (x, z, w, d, color) -> c.block(x, z, w, d, fade(color, a)));
        if (showStairs(v)) marks.stairs(pixelsPerBlock);
        if (r.code().equals("CHE")) marks.block(3, 3, 1, 1, CHEST);
        if (r.code().equals("LIB")) {
            marks.block(3, 5, 1, 1, CHEST);
            if (r.h() > 6) marks.block(12, 1, 1, 1, CHEST);
        }
        if (r.chest()) marks.block(3, 8, 1, 1, CHEST);
        if (r.code().equals("POR")) marks.block(5, 6, 1, 1, SPAWNER);
    }

    private void trace() {
        Vec3d prev = null;
        for (Vec3d p : run.tracePoints()) {
            if (prev != null && p.squaredDistanceTo(prev) < 100 && (!slice || Math.abs(p.y - level) < 3)
                    && c.visible(p.x, p.z, 10 * c.scale)) {
                c.line(c.sx(prev.x, prev.z), c.sy(prev.x, prev.z), c.sx(p.x, p.z), c.sy(p.x, p.z),
                        traceWidth, TRAIL);
            }
            prev = p;
        }
    }

    private void player() {
        var p = MinecraftClient.getInstance().player;
        if (p == null) return;
        double x = c.sx(p.getX(), p.getZ()), y = c.sy(p.getX(), p.getZ());
        double angle = Math.toRadians(p.yaw + 180) + rotation;
        double radius = mini ? Math.max(2.4, Math.min(5, c.scale)) : 5;
        c.reserve(x, y, radius);
        c.arrow(x, y, angle, radius * 1.45, 0xff0d1419);
        c.arrow(x, y, angle, radius, PLAYER);
        if (!mini && Math.hypot(mouseX - x, mouseY - y) <= radius) arrowHint = tr("legend.player");
    }

    private void label(Visible v) {
        Room r = v.room();
        if (alpha.get(r.id()) < .5 || r.depth() < 0) return;
        String depth = settings.layers.contains(DEPTH) ? Integer.toString(r.depth()) : "";
        String name = settings.layers.contains(TYPE) && v.elevationKnown() ? r.name() : "";
        double space = (r.w() - 1) * c.scale;
        if (!name.isEmpty() && (mini || (c.width(name + " " + depth) + 3) * font > space)) name = r.code();
        String value = (name + " " + depth).trim();
        if ((c.width(value) + 3) * font <= space && c.scale * r.d() > 11 * font) {
            c.label(value, c.sx(r.cx(), r.cz()), c.sy(r.cx(), r.cz()), font, WHITE, false);
        }
    }

    private void bar(Door door, double offset, double width, double thick, int color) {
        double x = door.cx() + door.dx() * offset, z = door.cz() + door.dz() * offset;
        double w = door.dx() == 0 ? width : thick, d = door.dz() == 0 ? width : thick;
        c.block(x - w * .5, z - d * .5, w, d, color);
    }

    private BeliefDigest.Estimate estimate(Door d) {
        if (frame.digest() == null) return null;
        return d.child() == frame.current() ? frame.digest().backtrack(d.child()) : frame.digest().forward(d.child());
    }

    private void doors() {
        long current = frame.current();
        Door choice = null;
        double best = 0;
        if (settings.layers.contains(PREDICTED)) {
            for (Exit exit : frame.layout().doors()) {
                Door d = exit.door();
                if (!d.touches(current)) continue;
                if (frame.policy() != null && Objects.equals(frame.policy().choice(), d.other(current))) choice = d;
                var e = estimate(d);
                if (e != null && e.probability > best) {
                    best = e.probability;
                    choice = d;
                }
            }
        }
        for (Exit exit : frame.layout().doors()) {
            Door d = exit.door();
            if (!c.visible(d.cx(), d.cz(), 3 * c.scale)) continue;
            double parentAlpha = alpha.getOrDefault(d.parent(), 0.);
            double childAlpha = alpha.getOrDefault(d.child(), 0.);
            double a = Math.max(parentAlpha, childAlpha);
            if (a <= 0 || (slice && (level < d.y() - 1 || level > d.y() + 2))) continue;
            boolean local = d.touches(current);
            boolean truth = local && settings.layers.contains(TRUTH) && run.plan.correct(d, current);
            boolean hidden = d.hidden() && (exit.frontier() || run.mode == Mode.FULL || !alpha.containsKey(d.child()));
            bar(d, -.5, 3, 1, fade(hidden ? WHITE : 0xff23333b, a));
            bar(d, .5, !hidden && d.narrow() ? 1 : 3, 1, fade(hidden ? WHITE : ICE, a));
            if (truth) bar(d, -.82, 3.5, .72, TRUTH_BAR);
            if (d == choice) bar(d, .82, 3.5, .72, PREDICTED_BAR);
            double x = c.sx(d.cx(), d.cz()), y = c.sy(d.cx(), d.cz());
            if (a <= .15) continue;
            boolean doorValue = local && settings.layers.contains(DOORS);
            boolean numeric = doorValue || (exit.frontier() && settings.layers.contains(FRONTIERS));
            BeliefDigest.Estimate estimate = numeric ? estimate(d) : null;
            Double probability = estimate == null ? null : Double.valueOf(estimate.probability);
            if (doorValue && frame.policy() != null) probability = frame.policy().values().get(d.other(current));
            if (probability != null && c.visible(d.cx(), d.cz(), 0)) {
                values.add(new NumberTag(x, y, local, doorValue, probability(probability),
                        truth, d == choice, probability, estimate, d, hidden));
            }
            double distance = Math.hypot(x - mouseX, y - mouseY);
            if (!mini && distance < Math.max(4, 1.5 * c.scale) && distance < nearest) {
                nearest = distance;
                hover.clear();
                hover.add(doorHeading(d, hidden));
                if (probability != null) describe(doorValue, probability, estimate, truth, d == choice);
            }
        }
    }

    private String doorHeading(Door d, boolean hidden) {
        return hidden ? tr("hover.hidden") : tr(d.child() == frame.current() ? "hover.back" : "hover.exit", d.y());
    }

    private void describe(boolean doorValue, double value, BeliefDigest.Estimate estimate, boolean truth, boolean predicted) {
        boolean nativeMode = frame.policy() != null;
        String key = nativeMode ? "hover.weight" : doorValue ? "hover.door" : "hover.frontier";
        String number = String.format(Locale.ROOT, "%.6g", value);
        if (!nativeMode) number += String.format(Locale.ROOT, " (%.2f%%)", value * 100);
        hover.add(tr(key, number));
        if (predicted) hover.add(tr("legend.predicted"));
        if (truth) hover.add(tr("legend.truth"));
        if (estimate != null && estimate.standardError != null)
            hover.add(String.format(Locale.ROOT, "SE  %.5g", estimate.standardError));
        if (estimate != null && estimate.ess != null)
            hover.add(String.format(Locale.ROOT, "ESS / run  %.5g", estimate.ess));
    }

    private boolean place(NumberTag tag, double y, double size) {
        var bounds = c.label(tag.text, tag.x, y, size, tag.doorValue ? WHITE : ICE, true, tag.truth, tag.predicted);
        if (bounds == null) return false;
        if (!mini && bounds.contains(mouseX, mouseY)) {
            hover.clear();
            hover.add(doorHeading(tag.door, tag.hidden));
            describe(tag.doorValue, tag.value, tag.estimate, tag.truth, tag.predicted);
            hover.add(tr("hover.size"));
        }
        return true;
    }

    private void number(NumberTag tag) {
        for (double shrink : new double[]{1, .85, .7}) {
            if (place(tag, tag.y, font * shrink)) return;
        }
        double size = font * .8;
        for (int i = 1; i <= (tag.local ? 3 : 2); i++) {
            for (int sign : new int[]{-1, 1}) {
                double y = tag.y + sign * i * 12 * size;
                if (place(tag, y, size)) {
                    c.line(tag.x, tag.y, tag.x, y - sign * 5 * size, .55, 0xaaa8d8de);
                    return;
                }
            }
        }
    }

    private int gridSize() {
        return Math.min(64, (int) Math.ceil(Math.hypot(c.right - c.left, c.bottom - c.top) / (32 * c.scale)) + 1);
    }

    private void grid() {
        int n = gridSize();
        int x = (int) Math.floor(c.centerX / 16), z = (int) Math.floor(c.centerZ / 16);
        for (int i = -n; i <= n; i++) {
            double u = (x + i) * 16, v = (z + i) * 16;
            int step = Math.max(4, (int) Math.ceil(5 / c.scale));
            for (int j = -n * 16; j < n * 16; j += step) {
                double px = x * 16 + j, pz = z * 16 + j;
                double endX = px + step * .5, endZ = pz + step * .5;
                c.line(c.sx(u, pz), c.sy(u, pz), c.sx(u, endZ), c.sy(u, endZ), .5, 0x806de2ed);
                c.line(c.sx(px, v), c.sy(px, v), c.sx(endX, v), c.sy(endX, v), .5, 0x806de2ed);
            }
        }
    }

    private void gridLabels() {
        int n = gridSize();
        for (int x = (int) (c.centerX / 16) - n; x <= c.centerX / 16 + n; x++) {
            for (int z = (int) (c.centerZ / 16) - n; z <= c.centerZ / 16 + n; z++) {
                if (c.visible(16*x, 16*z, 0)) {
                    c.label(x + "," + z, c.sx(16*x, 16*z) + 16, c.sy(16*x, 16*z) + 5, .65, ICE, false);
                }
            }
        }
    }
}
