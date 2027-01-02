package io.github.mjtb49.strongholdtrainer.map;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

/** One batch of colored quads. Text is painted afterwards so rotated maps keep upright labels. */
final class MapCanvas implements AutoCloseable {
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final MatrixStack matrices;
    private final BufferBuilder buffer = Tessellator.getInstance().getBuffer();
    private final List<Label> text = new ArrayList<>();
    private final List<Bounds> used = new ArrayList<>();
    final int left, top, right, bottom;
    final double centerX, centerZ, scale;
    private final double cos, sin;
    private record Label(String value, float x, float y, float font, int color) {}
    record Bounds(double x, double y, double w, double h) {
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
        boolean overlaps(Bounds b) {
            return x < b.x + b.w && b.x < x + w && y < b.y + b.h && b.y < y + h;
        }
    }

    MapCanvas(MatrixStack matrices, int left, int top, int width, int height,
              double x, double z, double scale, double rotation, int background) {
        this.matrices = matrices;
        this.left = left;
        this.top = top;
        this.right = left + width;
        this.bottom = top + height;
        this.centerX = x;
        this.centerZ = z;
        this.scale = scale;
        cos = Math.cos(rotation) * scale;
        sin = Math.sin(rotation) * scale;
        var window = client.getWindow();
        double pixel = window.getScaleFactor();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor((int) (left * pixel), window.getFramebufferHeight() - (int) (bottom * pixel),
                (int) (width * pixel), (int) (height * pixel));
        RenderSystem.disableDepthTest();
        RenderSystem.disableAlphaTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableTexture();
        RenderSystem.disableCull();
        RenderSystem.color4f(1, 1, 1, 1);
        buffer.begin(GL11.GL_QUADS, VertexFormats.POSITION_COLOR);
        rect(left, top, width, height, background);
    }

    double sx(double x, double z) { return (left + right) * .5 + (x - centerX) * cos - (z - centerZ) * sin; }
    double sy(double x, double z) { return (top + bottom) * .5 + (x - centerX) * sin + (z - centerZ) * cos; }
    boolean visible(double x, double z, double radius) {
        double a = sx(x, z), b = sy(x, z);
        return a + radius >= left && a - radius < right && b + radius >= top && b - radius < bottom;
    }

    private void point(double x, double y, int color) {
        buffer.vertex(matrices.peek().getModel(), (float) x, (float) y, 0)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, color >>> 24).next();
    }

    void rect(double x, double y, double w, double h, int color) {
        point(x, y, color);
        point(x, y + h, color);
        point(x + w, y + h, color);
        point(x + w, y, color);
    }

    void block(double x, double z, double w, double d, int color) {
        if (w <= 0 || d <= 0) return;
        double a = sx(x, z), b = sy(x, z);
        point(a, b, color);
        point(a - d * sin, b + d * cos, color);
        point(a + w * cos - d * sin, b + w * sin + d * cos, color);
        point(a + w * cos, b + w * sin, color);
    }

    void line(double x, double y, double u, double v, double thickness, int color) {
        double length = Math.hypot(u - x, v - y);
        if (length < .001) return;
        double dx = (v - y) * thickness / (2 * length);
        double dy = (x - u) * thickness / (2 * length);
        point(x - dx, y - dy, color);
        point(x + dx, y + dy, color);
        point(u + dx, v + dy, color);
        point(u - dx, v - dy, color);
    }

    private static final int SEGMENTS = 24;
    private static final double[] CIRCLE = new double[SEGMENTS + 1];
    static {
        for (int i = 0; i <= SEGMENTS; i++) CIRCLE[i] = Math.cos(i * Math.PI * 2 / SEGMENTS);
    }

    void circle(double x, double y, double radius, double thickness, int color, boolean dashed) {
        double inner = Math.max(0, radius - thickness);
        for (int i = 0; i < SEGMENTS; i++) {
            if (dashed && i % 4 >= 2) continue;
            double a = CIRCLE[i], b = CIRCLE[(i + 6) % SEGMENTS];
            double u = CIRCLE[i + 1], v = CIRCLE[(i + 7) % SEGMENTS];
            point(x + inner * a, y + inner * b, color);
            point(x + radius * a, y + radius * b, color);
            point(x + radius * u, y + radius * v, color);
            point(x + inner * u, y + inner * v, color);
        }
    }

    void arrow(double x, double y, double angle, double r, int color) {
        double dx = Math.sin(angle) * r, dy = -Math.cos(angle) * r;
        point(x + dx, y + dy, color);
        point(x - dx * .65 + dy * .64, y - dy * .65 - dx * .64, color);
        point(x - dx * .32, y - dy * .32, color);
        point(x - dx * .65 - dy * .64, y - dy * .65 + dx * .64, color);
    }

    void reserve(double x, double y, double r) { used.add(new Bounds(x - r, y - r, 2*r, 2*r)); }

    int width(String s) { return client.textRenderer.getWidth(s); }

    void caption(String s, int x, int y, int color) {
        caption(s, x, y, 1, color);
    }

    void caption(String s, double x, double y, double size, int color) {
        text.add(new Label(s, (float) x, (float) y, (float) size, color));
    }

    boolean tryReserve(Bounds area) {
        if (area.x < left || area.x + area.w > right || area.y < top || area.y + area.h > bottom)
            return false;
        for (Bounds old : used) if (old.overlaps(area)) return false;
        used.add(area);
        return true;
    }

    void label(String s, double x, double y, double font, int color, boolean offset) {
        label(s, x, y, font, color, offset, false, false);
    }

    Bounds label(String s, double x, double y, double font, int color, boolean offset,
                  boolean truth, boolean prediction) {
        double w = (width(s) + 3) * font, h = 11 * font;
        double a = x - w / 2, b = y - h / 2;
        if (offset) {
            a = Math.max(left + 1, Math.min(right - w - 1, a));
            b = Math.max(top + 1, Math.min(bottom - h - 1, b));
        }
        Bounds area = new Bounds(a, b, w, h);
        if (!tryReserve(area)) return null;
        rect(a, b, w, h, 0xf0111821);
        if (truth) rect(a, b, w, font, MapRenderer.TRUTH_BAR);
        if (prediction) rect(a, b + h - font, w, font, MapRenderer.PREDICTED_BAR);
        text.add(new Label(s, (float) (a + font * 1.5), (float) (b + font * 1.5), (float) font, color));
        return area;
    }

    @Override public void close() {
        try {
            Tessellator.getInstance().draw();
            RenderSystem.enableTexture();
            RenderSystem.enableAlphaTest();
            RenderSystem.enableCull();
            for (Label label : text) {
                matrices.push();
                matrices.translate(label.x, label.y, 0);
                matrices.scale(label.font, label.font, 1);
                client.textRenderer.draw(matrices, label.value, 0, 0, label.color);
                matrices.pop();
            }
        } finally {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            RenderSystem.enableDepthTest();
            RenderSystem.enableTexture();
            RenderSystem.enableAlphaTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.color4f(1, 1, 1, 1);
        }
    }
}
