package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSession.Disclosure;

import java.util.*;

/** Integer room bounds are half-open. Doors point from the generating room to its child. */
final class FloorPlan {
    enum Mode { EXPLORATION, FOG, FULL }

    record Room(long id, String name, String code, String facing, int depth,
                int x, int y, int z, int w, int h, int d, boolean chest) {
        double cx() { return x + w * .5; }
        double cz() { return z + d * .5; }
        boolean contains(double px, double pz) {
            return x <= px && px < x + w && z <= pz && pz < z + d;
        }
        boolean overlaps(Room other) {
            return x < other.x + other.w && x + w > other.x && z < other.z + other.d && z + d > other.z;
        }
        Room previewAt(Door entrance, Disclosure grant) {
            // Match the generator's entry offsets, including the six-block drop in stairs.
            int below = switch (code) {
                case "STA", "SPI", "SPI*" -> 7;
                case "FIV" -> 3;
                default -> 1;
            };
            int height = switch (code) {
                case "STA", "SPI", "SPI*" -> 11;
                case "FIV" -> 9;
                case "POR" -> 8;
                case "SQU" -> 7;
                // Both library variants have the same floor. Only draw their common span
                // until the observation singles out a variant.
                case "LIB" -> grant == Disclosure.LIBRARY ? 6 : h;
                default -> 5;
            };
            return new Room(id, name, code, facing, depth, x, entrance.y - below, z, w, height, d, false);
        }
    }

    record Door(long parent, long child, int x, int y, int z, int dx, int dz,
                boolean narrow, boolean hidden) {
        // x,z are the center block of the child-side threshold.
        double cx() { return x + .5 - dx * .5; }
        double cz() { return z + .5 - dz * .5; }
        boolean touches(long id) { return parent == id || child == id; }
        long other(long id) { return child == id ? parent : child; }
    }

    record Visible(Room room, Disclosure state, boolean inferred, boolean adjacent) {
        boolean visited() { return state == Disclosure.VISITED; }
        boolean elevationKnown() { return visited() || state == Disclosure.KNOWN || state == Disclosure.LIBRARY; }
        boolean showStairs() {
            return elevationKnown() && switch (room.code) {
                case "SPI", "SPI*", "STA", "FIV" -> true;
                default -> false;
            };
        }
    }

    record Exit(Door door, boolean frontier) {
        // A backtrack total can include many other leaves. Never mix the two partitions.
        boolean showNumber(boolean localValue, boolean frontierView) {
            return frontierView ? frontier : localValue;
        }
    }
    // Schematic coordinates only. The anchor is the last room with a public footprint.
    record Node(long id, long anchor, int thresholdY, double fromX, double fromZ, double x, double z,
                String code, int depth, Disclosure state, boolean frontier) {
        boolean uncertain() {
            return state == Disclosure.HIDDEN || state == Disclosure.UNRESOLVED || state == Disclosure.DEAD_END;
        }
    }

    record Layout(List<Visible> rooms, List<Exit> doors, Map<Long, List<Room>> overlaps,
                  Map<Long, Node> nodes,
                  int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        double opacity(Room room, int y, boolean slice) {
            if (slice) return room.y <= y && y < room.y + room.h ? 1 : 0;
            int delta = Math.abs(room.y - y);
            List<Room> stacked = overlaps.get(room.id);
            if (stacked == null) return Math.max(.6, 1 - delta * .05);
            for (Room other : stacked) {
                int distance = Math.abs(other.y - y);
                if (distance < delta || (distance == delta && other.y > room.y)) return .1;
            }
            return Math.max(.3, 1 - Math.pow(delta, .8) * .25);
        }
    }

    final Map<Long, Room> rooms;
    final List<Door> doors;
    final Set<Long> portalPath;

    FloorPlan(Map<Long, Room> rooms, List<Door> doors) {
        this.rooms = Collections.unmodifiableMap(new LinkedHashMap<>(rooms));
        this.doors = List.copyOf(doors);
        Map<Long, Long> parents = new HashMap<>();
        for (Door door : doors) parents.put(door.child, door.parent);
        Set<Long> route = new HashSet<>();
        for (Room room : rooms.values()) {
            if (!room.code.equals("POR")) continue;
            Long id = room.id;
            while (id != null && route.add(id)) id = parents.get(id);
        }
        portalPath = Set.copyOf(route);
    }

    boolean correct(Door door, long current) {
        return door.parent == current ? portalPath.contains(door.child)
                : door.child == current && !portalPath.contains(current);
    }

    Layout project(Mode mode, long current, Set<Long> entered, Map<Long, Disclosure> view,
                   Set<Long> frontiers, boolean nativeMode) {
        Map<Long, Room> shown = new LinkedHashMap<>();
        Map<Long, Disclosure> state = new HashMap<>();
        Set<Long> adjacent = new HashSet<>();
        Map<Long, List<Door>> byParent = new HashMap<>();
        List<Door> roots = new ArrayList<>();
        for (Door door : doors) {
            if (door.touches(current)) adjacent.add(door.other(current));
        }
        if (mode == Mode.FULL) {
            shown.putAll(rooms);
        } else if (nativeMode) {
            for (long id : entered) if (rooms.containsKey(id)) shown.put(id, rooms.get(id));
        } else {
            // Only anchored footprints participate in overlap detection and slicing.
            // Even the failed placements have an incoming door with the original slot hash.
            state.putAll(view);
            view.forEach((id, grant) -> {
                if (grant == Disclosure.VISITED && rooms.containsKey(id)) shown.put(id, rooms.get(id));
            });
            // Walk public edges in parent order. A missing footprint blocks
            // all descendant geometry, even for a positively identified room.
            for (Door d : doors) if (view.containsKey(d.child))
                byParent.computeIfAbsent(d.parent, k -> new ArrayList<>()).add(d);
            var pending = new ArrayDeque<>(shown.keySet());
            while (!pending.isEmpty()) {
                for (Door door : byParent.getOrDefault(pending.remove(), List.of())) {
                    Disclosure grant = view.get(door.child);
                    if (grant == Disclosure.VISITED) continue;
                    if (grant == Disclosure.KNOWN || grant == Disclosure.LIBRARY) {
                        Room source = rooms.get(door.child);
                        if (source != null) {
                            shown.put(door.child, source.previewAt(door, grant));
                            pending.add(door.child);
                        }
                    } else {
                        roots.add(door);
                    }
                }
            }
            // Portal entry stops the backend before a final step is submitted.
            Room here = rooms.get(current);
            if (here != null && here.code.equals("POR")) {
                shown.put(current, here);
                state.put(current, Disclosure.VISITED);
            }
        }
        if (mode == Mode.FOG) shown.keySet().removeIf(id -> id != current && !adjacent.contains(id));

        List<Visible> visible = new ArrayList<>();
        List<Exit> exits = new ArrayList<>();
        Map<Long, List<Room>> overlaps = new HashMap<>();
        int left = Integer.MAX_VALUE, top = left, low = left;
        int right = Integer.MIN_VALUE, bottom = right, high = right;
        for (Room room : shown.values()) {
            left = Math.min(left, room.x);
            right = Math.max(right, room.x + room.w);
            top = Math.min(top, room.z);
            bottom = Math.max(bottom, room.z + room.d);
            low = Math.min(low, room.y);
            high = Math.max(high, room.y + room.h - 1);
            for (Visible v : visible) {
                if (!room.overlaps(v.room)) continue;
                overlaps.computeIfAbsent(room.id, k -> new ArrayList<>()).add(v.room);
                overlaps.computeIfAbsent(v.room.id, k -> new ArrayList<>()).add(room);
            }
            visible.add(new Visible(room, state.getOrDefault(room.id, Disclosure.VISITED),
                    !nativeMode && view.get(room.id) == Disclosure.VISITED && !entered.contains(room.id),
                    adjacent.contains(room.id)));
        }
        Map<Long, Node> nodes = topology(roots, byParent, shown, view, frontiers, mode, current);
        for (Node n : nodes.values()) {
            left = Math.min(left, (int) Math.floor(n.x - 1));
            right = Math.max(right, (int) Math.ceil(n.x + 1));
            top = Math.min(top, (int) Math.floor(n.z - 1));
            bottom = Math.max(bottom, (int) Math.ceil(n.z + 1));
        }
        for (Door door : doors) {
            if (!shown.containsKey(door.parent)) continue;
            Disclosure child = view.get(door.child);
            // Native has no public neighboring room descriptions, but still scores the
            // current thresholds. A full view can also label a failed hidden attempt.
            if (!shown.containsKey(door.child) && !nodes.containsKey(door.child) && !(nativeMode && door.parent == current)
                    && !(mode == Mode.FULL && child == Disclosure.HIDDEN)) continue;
            if (mode != Mode.FULL && !nativeMode && child == null) continue;
            boolean frontier = !nativeMode && frontiers.contains(door.child);
            if (mode != Mode.FULL && !nativeMode) {
                door = new Door(door.parent, door.child, door.x, door.y, door.z, door.dx, door.dz,
                        child != Disclosure.HIDDEN && child != Disclosure.UNRESOLVED && child != Disclosure.DEAD_END
                                && child != Disclosure.UNKNOWN_DOOR && door.narrow, child == Disclosure.HIDDEN);
            }
            exits.add(new Exit(door, frontier));
        }
        return new Layout(visible, exits, overlaps, Collections.unmodifiableMap(nodes), left, top, right, bottom, low, high);
    }

    private Map<Long, Node> topology(List<Door> roots, Map<Long, List<Door>> byParent,
                                     Map<Long, Room> shown, Map<Long, Disclosure> view,
                                     Set<Long> frontiers, Mode mode, long current) {
        record Link(long id, long anchor, int y, double x, double z, double angle, int depth) {}
        Map<Long, Node> nodes = new LinkedHashMap<>();
        var pending = new ArrayDeque<Link>();
        // Failed attempts are appended by MapRun. Do not let generation order break placement ties.
        roots.sort(Comparator.comparingLong(Door::child));
        for (Door d : roots) {
            if (!shown.containsKey(d.parent) || (mode == Mode.FOG && d.parent != current)) continue;
            pending.add(new Link(d.child, d.parent, d.y, d.cx(), d.cz(), Math.atan2(d.dz, d.dx),
                    shown.get(d.parent).depth + 1));
        }
        while (!pending.isEmpty()) {
            Link p = pending.remove();
            if (nodes.containsKey(p.id) || shown.containsKey(p.id)) continue;
            Disclosure state = view.get(p.id);
            String code = switch (state) {
                case KNOWN, LIBRARY -> rooms.get(p.id).code;
                case SHORT_CORRIDOR -> "SMA";
                default -> "?";
            };
            double length = 4.5;
            double x = p.x, z = p.z, angle = p.angle;
            // Prefer the exit direction. Bend a schematic edge around disclosed rooms and other nodes.
            for (int i = 0; i <= 18; i++) {
                int turn = i % 9;
                angle = p.angle + (turn % 2 == 0 ? -1 : 1) * ((turn + 1) / 2) * Math.PI / 8;
                double step = length + 1.5 * (i / 9);
                x = p.x + step * Math.cos(angle);
                z = p.z + step * Math.sin(angle);
                if (free(x, z, shown.values(), nodes.values())) break;
            }
            nodes.put(p.id, new Node(p.id, p.anchor, p.y, p.x, p.z, x, z, code, p.depth,
                    state, frontiers.contains(p.id)));
            if (mode == Mode.FOG) continue;
            // Use only public child identities beyond the threshold. No world coordinates,
            // facing, door widths or lengths from the hidden parts of the generated tree.
            var children = byParent.getOrDefault(p.id, List.of());
            if (children.size() > 1) children.sort(Comparator.comparingLong(Door::child));
            for (int i = 0; i < children.size(); i++) {
                double spread = (i - (children.size() - 1) * .5) * Math.PI / 3;
                pending.add(new Link(children.get(i).child, p.anchor, p.y, x, z, angle + spread, p.depth + 1));
            }
        }
        return nodes;
    }

    private static boolean free(double x, double z, Collection<Room> shown, Collection<Node> nodes) {
        for (Room r : shown) {
            if (x > r.x - 1 && x < r.x + r.w + 1 && z > r.z - 1 && z < r.z + r.d + 1) return false;
        }
        for (Node n : nodes) if (Math.hypot(n.x - x, n.z - z) < 2.8) return false;
        return true;
    }
}
