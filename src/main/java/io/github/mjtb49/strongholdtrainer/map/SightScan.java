package io.github.mjtb49.strongholdtrainer.map;

import java.util.*;
import java.util.function.Function;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;
import static io.github.mjtb49.strongholdtrainer.map.SightCone.*;
import static io.github.mjtb49.strongholdtrainer.map.SightSettings.Gate;

/** Calibration measurements of the generated subtree. Never published to the sampler or map. */
final class SightScan {
    enum View { LIVE, ENTER, PEEK }
    enum Panel { OPEN, WINDOW, MISSING }
    record Slot(int index, int control, String name, Face near, Door door, Gate exitGate) {
        Gate thresholdFor(Gate gate) { return gate == Gate.EXIT ? exitGate : gate; }
    }
    record SideEvidence(String side, double effective) {}
    record Row(long parent, Slot slot, String path, Gate gate, double raw, double effective, boolean pass,
               String result, Face face, SideEvidence evidence, double shortAngle, Point eye) {
        Gate thresholdGate() { return slot.thresholdFor(gate); }
    }
    private final FloorPlan plan;
    private final Map<Long,List<Slot>> slots = new HashMap<>();
    private final Map<Long,Door> entries = new HashMap<>();
    private final SightSettings settings;
    private final Function<Door,Panel> state;

    SightScan(FloorPlan plan, List<Door> failed, SightSettings settings, Function<Door,Panel> state) {
        this.plan = plan;
        this.settings = settings;
        this.state = state;
        Map<Long,List<Door>> attempts = new HashMap<>();
        for (Door d : plan.doors) {
            attempts.computeIfAbsent(d.parent(), key -> new ArrayList<>()).add(d);
            entries.put(d.child(), d);
        }
        for (Door d : failed) attempts.computeIfAbsent(d.parent(), key -> new ArrayList<>()).add(d);
        for (Room r : plan.rooms.values()) slots.put(r.id(), frames(r, attempts.getOrDefault(r.id(), List.of())));
    }

    private static int dx(Room r) { return switch (r.facing()) { case "east" -> 1; case "west" -> -1; default -> 0; }; }
    private static int dz(Room r) { return switch (r.facing()) { case "south" -> 1; case "north" -> -1; default -> 0; }; }

    private static Point position(Room r, int along, int side, int height) {
        int x = dx(r), z = dz(r);
        return new Point(r.x() + .5 + (x == 0 ? side : x > 0 ? along : r.w()-1-along),
                r.y() + height + 2.62,
                r.z() + .5 + (z == 0 ? side : z > 0 ? along : r.d()-1-along));
    }

    Point eye(Room r, View view, Point live) {
        if (view == View.LIVE) return live;
        if (view == View.PEEK) {
            Door d = entries.get(r.id());
            if (d != null) return new Point(d.x()+.5, d.y()+1.62, d.z()+.5);
            return position(r, 0, 2, 6);
        }
        return switch (r.code()) {
            case "FIV" -> position(r,2,5,2);
            case "SQU" -> position(r,2,5,0);
            case "LIB", "POR" -> position(r,1,5,0);
            case "LEF", "RIG", "COR" -> new Point(r.cx(), r.y()+2.62, r.cz());
            case "SPI", "SPI*" -> position(r,2,2,1);
            case "STA" -> position(r,6,2,1);
            case "SMA" -> position(r,0,2,0);
            default -> position(r,1,2,0);
        };
    }

    static List<Slot> frames(Room r, List<Door> attempts) {
        int x = dx(r), z = dz(r);
        boolean five = r.code().equals("FIV"), turn = r.code().equals("LEF") || r.code().equals("RIG");
        boolean mirror = five && x + z < 0;
        int count = switch (r.code()) {
            case "LIB", "POR", "SMA" -> 0;
            case "COR", "SQU" -> 3;
            case "FIV" -> 5;
            default -> 1;
        };
        List<Slot> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int control = mirror && i != 0 ? ((i-1) ^ 1) + 1 : i;
            int u = x, v = z;
            double ax, az, ay = r.y() + 2.5;
            String label = "前";
            if (i == 0 && !turn) {
                double side = five ? 6.5 : r.code().equals("SQU") ? 5.5 : 2.5;
                ax = r.x() + (x == 0 ? side : x > 0 ? r.w() - 1 : 1);
                az = r.z() + (z == 0 ? side : z > 0 ? r.d() - 1 : 1);
            } else {
                int sign = turn ? (r.code().equals("LEF") ? z-x : x-z) : i <= (five ? 2 : 1) ? -1 : 1;
                u = sign * Math.abs(z);
                v = sign * Math.abs(x);
                double along = five ? (i % 2 == 1 ? 2.5 : 8.5)
                        : turn ? 2.5 : r.code().equals("COR") ? 3.5 : 5.5;
                ax = r.x() + (u == 0 ? along : u > 0 ? r.w() - 1 : 1);
                az = r.z() + (v == 0 ? along : v > 0 ? r.d() - 1 : 1);
                label = sign == z-x ? "左" : "右";
                if (five) {
                    boolean low = control % 2 == 1;
                    label += low ? "下" : "上";
                    ay += low ? 2 : 4;
                }
            }
            Face near = new Face(new Point(ax, ay, az), u, v);
            Face shared = near.advance(1);
            Door target = null;
            for (Door d : attempts) {
                if (d.dx() == u && d.dz() == v && d.cx() == shared.center().x()
                        && d.cz() == shared.center().z() && d.y() + 1.5 == ay) {
                    target = d;
                    break;
                }
            }
            Gate exitGate = i != 0 && r.code().equals("COR") ? Gate.COR_SIDE : Gate.EXIT;
            result.add(new Slot(i, control, label, near, target, exitGate));
        }
        return List.copyOf(result);
    }

    List<Row> scan(Room room, View view, Point live) {
        Point center = eye(room, view, live);
        List<Row> first = scan(room, center);
        if (!settings.environmentRules || view != View.ENTER) return first;
        Point extra;
        switch (room.code()) {
            case "LEF", "RIG" -> {
                Face exit = slots.get(room.id()).get(0).near();
                extra = center.add(exit.dx(), 0, exit.dz());
            }
            case "FIV" -> extra = center.add(2 * dx(room), 1, 2 * dz(room));
            case "COR" -> extra = center.add(-dx(room), 0, -dz(room));
            default -> { return first; }
        }
        List<Row> second = scan(room, extra, room.code().equals("COR"));
        if (second.isEmpty()) return first;
        // Keep the complete measurement from one eye. Never combine angular
        // area from one position with the short angle from another.
        record Key(long parent, int slot, Gate gate) {}
        Map<Key,Row> best = new LinkedHashMap<>();
        for (List<Row> rows : List.of(first, second)) {
            for (Row row : rows) {
                Key key = new Key(row.parent, row.slot.index, row.gate);
                best.merge(key, row, (a, b) -> {
                    if (a.pass != b.pass) return b.pass ? b : a;
                    return b.effective > a.effective ? b : a;
                });
            }
        }
        for (Row row : List.copyOf(best.values())) {
            if (row.pass && row.gate != Gate.EXIT && row.gate != Gate.DOOR && row.gate != Gate.DEAD_END)
                best.remove(new Key(row.parent, row.slot.index, Gate.DEAD_END));
        }
        return best.values().stream().sorted(Comparator.comparingInt(r -> plan.rooms.get(r.parent).depth())).toList();
    }

    List<Row> scan(Room room, Point eye) {
        return scan(room, eye, false);
    }

    private List<Row> scan(Room room, Point eye, boolean sidesOnly) {
        List<Row> rows = new ArrayList<>();
        SightCone initial = new SightCone(eye);
        Door entry = entries.get(room.id());
        if (entry != null) {
            double along = (eye.x()-entry.cx())*entry.dx() + (eye.z()-entry.cz())*entry.dz();
            // At a peek (or a live eye within the threshold), the inner jamb is still ahead.
            if (along >= 0 && along < 1) {
                Face inner = new Face(new Point(entry.cx(),entry.y()+1.5,entry.cz()),entry.dx(),entry.dz()).advance(1);
                initial = throughFrame(initial, inner, entry.narrow());
            }
        }
        inspect(room, initial, 1, "", true, null, rows, sidesOnly);
        // Stable within a level. Keep nearby side exits above distant branches in the HUD.
        rows.sort(Comparator.comparingInt(r -> plan.rooms.get(r.parent()).depth()));
        return List.copyOf(rows);
    }

    private static SightCone throughFrame(SightCone cone, Face face, boolean narrow) {
        return narrow ? cone.through(face, -.5, .5, -1.5, .5) : cone.through(face);
    }

    private boolean wide(SightCone cone) {
        return settings.value(Gate.WIDTH) == 0 || cone.shortAngle()*settings.value(Gate.WIDTH) >= 1;
    }

    private boolean check(List<Row> out, Room r, Slot s, String path, Gate g, SightCone cone,
                          double penalty, String result, Face face) {
        double effective = cone.sr / penalty;
        boolean pass = effective >= 1 / settings.value(s.thresholdFor(g)) && (g == Gate.EXIT || wide(cone));
        out.add(new Row(r.id(), s, path, g, cone.sr, effective, pass, pass ? result : "未知", face, null, cone.shortAngle(), cone.eye));
        return pass;
    }

    private void inspectChild(Room room, Slot s, String path, Face entry, SightCone shared,
                              double priorPenalty, boolean solid, List<Row> out) {
        Room child = plan.rooms.get(s.door.child());
        if (child == null) {
            boolean wall = check(out, room, s, path, Gate.NONE, shared, priorPenalty, Gate.NONE.label, entry);
            if (!wall && settings.environmentRules)
                check(out, room, s, path, Gate.DEAD_END, shared, priorPenalty, "死胡同", entry);
            return;
        }
        Face back = entry.advance(1);
        // 1.16.1 oak/iron upper panel, window bounds in texture pixels [3,13) x [3,11).
        // Keep one bounding rectangle; the vertical texture axis points downwards.
        SightCone aperture = solid ? shared.through(entry, -5./16, 5./16, -3./16, 5./16)
                : throughFrame(shared, entry, s.door.narrow());
        SightCone into = throughFrame(aperture, back, s.door.narrow());
        double penalty = solid ? priorPenalty * settings.value(Gate.PENALTY) : priorPenalty;
        Gate type = Gate.type(child.code());
        double effective = into.sr / penalty;
        boolean known = effective >= 1 / settings.value(type) && wide(into);
        // Use the wall surface for both classes. A wood or iron door rules out a dead end.
        if (settings.environmentRules && !known && !s.door.narrow())
            check(out, room, s, path, Gate.DEAD_END, shared, priorPenalty, type == Gate.SMA ? "死胡同" : "非死胡同", entry);
        SightCone[] measured = null;
        SideEvidence evidence = null;
        if (!known && (type == Gate.COR || settings.environmentRules && type == Gate.FIV)) {
            // Resolve the type before emitting either side. A failed attempt still cut an
            // opening, but a blank wall alone tells us nothing about the room type.
            var sides = slots.get(child.id());
            for (Slot side : sides) {
                if (side.index == 0 || side.door == null) continue;
                if (measured == null) measured = new SightCone[sides.size()];
                measured[side.index] = into.through(side.near);
                double sideAngle = measured[side.index].sr / penalty;
                var sideEntry = measured[side.index].through(side.near.advance(1));
                boolean doorCue = settings.environmentRules && sides.get(side.control).door != null
                        && sideEntry.sr / penalty >= 1 / settings.value(Gate.DOOR) && wide(sideEntry);
                if ((type == Gate.COR && sideAngle >= 1 / settings.value(side.exitGate)) || doorCue) {
                    evidence = new SideEvidence(side.name, sideAngle);
                    known = true;
                    break;
                }
            }
        }
        out.add(new Row(room.id(), s, path, type, into.sr, effective, known,
                known ? type.label : "未知", back, evidence, into.shortAngle(), into.eye));
        if (into.sr > 1e-14) inspect(child, into, penalty, path + "›", known, measured, out, false);
    }

    private void inspect(Room room, SightCone parent, double penalty, String prefix, boolean known,
                         SightCone[] measured, List<Row> out, boolean sidesOnly) {
        var exits = slots.get(room.id());
        for (Slot s : exits) {
            // Restrict the second corridor view only at the entry room.
            if (sidesOnly && (s.index == 0 || s.door == null)) continue;
            // The main continuation (including a bend) does not require a known type.
            if (s.index != 0 && !known) continue;
            SightCone front = measured == null ? null : measured[s.index];
            if (front == null) front = parent.through(s.near);
            if (front.sr <= 1e-14) continue;
            String path = prefix + s.name;
            // The paired generation attempt controls the opening in mirrored five-ways.
            boolean open = exits.get(s.control).door != null;
            boolean guaranteed = known && (s.index == 0 || room.code().equals("SQU"));
            if (settings.environmentRules) {
                SightCone entryCone = front.through(s.near.advance(1));
                boolean cue = open && s.door != null && entryCone.sr / penalty >= 1 / settings.value(Gate.DOOR)
                        && wide(entryCone);
                boolean seen = guaranteed || cue || front.sr / penalty >= 1 / settings.value(s.exitGate);
                out.add(new Row(room.id(),s,path,Gate.EXIT,front.sr,front.sr/penalty,seen,
                        seen ? (open ? "有口" : "无口") : "未知",s.near,null,front.shortAngle(),front.eye));
                if (!seen) continue;
            } else if (s.index != 0 && room.code().equals("SQU")) {
                if (front.sr / penalty < 1 / settings.value(Gate.EXIT)) continue;
            } else if (!check(out, room, s, path, Gate.EXIT, front, penalty, open ? "有口" : "无口", s.near)) continue;
            if (!open || s.door == null) continue;
            Face entry = s.near.advance(1);
            SightCone shared = front.through(entry);
            if (shared.sr <= 1e-14) continue;
            Panel panel = state.apply(s.door);
            if (panel == Panel.MISSING) {
                out.add(new Row(room.id(), s, path, Gate.DOOR, shared.sr, shared.sr / penalty, false, "未加载", entry, null, shared.shortAngle(), shared.eye));
                continue;
            }
            boolean solid = panel == Panel.WINDOW;
            if (!check(out, room, s, path, Gate.DOOR, shared, penalty, solid ? "关门" : "通透", entry)) continue;
            inspectChild(room, s, path, entry, shared, penalty, solid, out);
        }
    }
}
