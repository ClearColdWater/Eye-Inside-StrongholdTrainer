package io.github.mjtb49.strongholdtrainer.map;

import java.util.ArrayList;
import java.util.List;

/** Intersection of aperture cones at a common eye. No longitude seam or pixel sampling. */
final class SightCone {
    record Point(double x, double y, double z) {
        Point add(double dx, double dy, double dz) { return new Point(x + dx, y + dy, z + dz); }
        Point minus(Point b) { return add(-b.x, -b.y, -b.z); }
        double dot(Point b) { return x * b.x + y * b.y + z * b.z; }
        Point cross(Point b) { return new Point(y*b.z-z*b.y, z*b.x-x*b.z, x*b.y-y*b.x); }
        Point scale(double w) { return new Point(x*w, y*w, z*w); }
        Point unit() { return scale(1 / Math.sqrt(dot(this))); }
    }

    // The center is on a block face. Local horizontal offsets increase with world x or z.
    record Face(Point center, int dx, int dz) {
        Face advance(double distance) { return new Face(center.add(distance * dx, 0, distance * dz), dx, dz); }
        Point at(double u, double v) { return center.add(Math.abs(dz)*u, v, Math.abs(dx)*u); }
    }

    final Point eye;
    private final List<Point> rays;
    final double sr;

    SightCone(Point eye) {
        this.eye = eye;
        rays = null;
        sr = 4 * Math.PI;
    }

    private SightCone(SightCone previous, List<Point> rays) {
        this.eye = previous.eye;
        this.rays = rays;
        double area = 0;
        for (int i = 2; i < rays.size(); i++) {
            Point a = rays.get(0), b = rays.get(i - 1), c = rays.get(i);
            area += 2 * Math.atan2(Math.abs(a.dot(b.cross(c))), 1 + a.dot(b) + b.dot(c) + c.dot(a));
        }
        sr = Math.min(previous.sr, area);
    }

    double shortAngle() {
        if (sr <= 1e-14 || rays == null) return 0;
        Point ref = rays.get(0), a = rays.get(rays.size()-1);
        double left = 0, right = 0, lo = 1, hi = -1;
        for (Point b : rays) {
            double az = Math.atan2(b.x*ref.z-ref.x*b.z, b.x*ref.x+b.z*ref.z);
            left = Math.min(left,az);
            right = Math.max(right,az);
            lo = Math.min(lo,b.y);
            hi = Math.max(hi,b.y);
            double d = a.dot(b), da = b.y-a.y*d, db = b.y*d-a.y;
            if (da*db < 0) {
                Point n = a.cross(b);
                double n2 = n.dot(n);
                if (n2 > 1e-24) {
                    double y = Math.sqrt((n.x*n.x+n.z*n.z)/n2);
                    if (da > 0) hi = Math.max(hi,y);
                    else lo = Math.min(lo,-y);
                }
            }
            a = b;
        }
        return Math.min(right-left,Math.asin(Math.min(1,hi))-Math.asin(Math.max(-1,lo)));
    }

    SightCone through(Face f) { return through(f, -1.5, 1.5, -1.5, 1.5); }

    SightCone through(Face f, double left, double right, double bottom, double top) {
        if (sr == 0) return this;
        Point center = f.center.minus(eye);
        if (center.x * f.dx + center.z * f.dz <= 0 || left >= right || bottom >= top)
            return new SightCone(this, List.of());
        List<Point> corners = List.of(f.at(left, bottom).minus(eye).unit(), f.at(right, bottom).minus(eye).unit(),
                f.at(right, top).minus(eye).unit(), f.at(left, top).minus(eye).unit());
        if (rays == null) return new SightCone(this, corners);
        List<Point> p = rays;
        for (int i = 0; i < 4 && p.size() >= 3; i++) {
            Point n = corners.get(i).cross(corners.get((i + 1) % 4));
            // For an asymmetric door window the center of the full frame may be outside.
            if (n.dot(corners.get((i + 2) % 4)) < 0) n = n.scale(-1);
            p = clip(p, n);
        }
        return new SightCone(this, p);
    }

    private static List<Point> clip(List<Point> polygon, Point n) {
        List<Point> result = new ArrayList<>(polygon.size() + 1);
        Point a = polygon.get(polygon.size() - 1);
        double da = n.dot(a);
        for (Point b : polygon) {
            double db = n.dot(b);
            if ((da < 0 && db > 0) || (da > 0 && db < 0)) {
                Point t = a.scale(Math.abs(db));
                result.add(t.add(b.x*Math.abs(da), b.y*Math.abs(da), b.z*Math.abs(da)).unit());
            }
            if (db >= 0) result.add(b);
            a = b;
            da = db;
        }
        return result;
    }
}
