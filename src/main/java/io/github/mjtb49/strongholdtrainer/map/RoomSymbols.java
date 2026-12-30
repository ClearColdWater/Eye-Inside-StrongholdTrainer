package io.github.mjtb49.strongholdtrainer.map;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.Room;

/** Coordinates follow the piece generator: local z increases from the entrance to the far end. */
record RoomSymbols(Room room, Blocks blocks) {
    @FunctionalInterface
    interface Blocks {
        void fill(double x, double z, double width, double depth, int color);
    }

    static final int HIGH = 0xffffbe5d, LOW = 0xff65d6fa;
    private static final int RAIL = 0xffb0c9c0, SHADOW = 0xff23333b;

    // Piece orientation includes reflections. Rotating a north-facing symbol would swap the lanes.
    void block(double x, double z, double w, double d, int color) {
        int x0 = room.x(), z0 = room.z();
        switch (room.facing()) {
            case "east" -> blocks.fill(x0 + z, z0 + x, d, w, color);
            case "west" -> blocks.fill(x0 + room.w() - z - d, z0 + x, d, w, color);
            case "north" -> blocks.fill(x0 + x, z0 + room.d() - z - d, w, d, color);
            default -> blocks.fill(x0 + x, z0 + z, w, d, color);
        }
    }

    void stairs(double pixelsPerBlock) {
        // Leave a full block at the walls for the doors. Keep treads distinct even on a small HUD.
        if (room.code().equals("FIV")) {
            crossing(pixelsPerBlock);
        } else {
            int length = room.code().equals("STA") ? 6 : 3;
            int count = treadCount(length, length == 6 ? 6 : 4, pixelsPerBlock);
            flight(this::block, 2.5, 1, length, count, true, HIGH, LOW);
        }
    }

    private static int treadCount(int length, int max, double pixelsPerBlock) {
        return Math.max(2, Math.min(max, (int) (length * pixelsPerBlock / 2)));
    }

    // Both straight and spiral stairs descend as local z increases. Width always encodes height.
    static void flight(Blocks out, double x, double z, double length, int count,
                       boolean descends, int start, int end) {
        double pitch = length / count;
        for (int i = 0; i < count; i++) {
            double t = (double) i / (count - 1);
            double half = .5 + .84 * (descends ? 1 - t : t);
            int color = start == end ? start : interpolate(start, end, t);
            out.fill(x - half, z + (i + .30) * pitch, 2 * half, pitch * .40, color);
        }
    }

    private static int interpolate(int from, int to, double t) {
        int color = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = from >> shift & 255, b = to >> shift & 255;
            color |= (int) Math.round(a + (b - a) * t) << shift;
        }
        return color;
    }

    private void crossing(double pixelsPerBlock) {
        // The two exposed flights sit side by side before the bridge, even with no side exits.
        int count = treadCount(3, 4, pixelsPerBlock);
        flight(this::block, 2.5, 4, 3, count, false, HIGH, HIGH);
        flight(this::block, 6.5, 4, 3, count, true, LOW, LOW);
        double stroke = Math.min(.34, Math.max(.18, 1 / pixelsPerBlock));
        block(4, 4, 1, 3, 0x6923333b);
        block(8, 4, 1, 3, 0x6923333b);
        block(1, 7, 8, 3, 0x40b0c9c0);
        block(1.2, 7, 7.6, stroke, RAIL);
        block(1.2, 10 - stroke, 7.6, stroke, RAIL);
        // Only the concealed section of the lower passage has dashed edges.
        for (int side = 0; side < 2; side++) {
            double x = 5.25 + side * 2.5;
            for (int i = 0; i < 3; i++) {
                double z = 7.4 + i * .88;
                block(x - stroke, z, 2 * stroke, .44, SHADOW);
                block(x - stroke * .5, z, stroke, .44, RAIL);
            }
        }
    }
}
