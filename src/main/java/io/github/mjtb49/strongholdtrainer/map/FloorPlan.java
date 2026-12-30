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
        Room previewAt(Door entrance) {
            // A known footprint does not grant the floor or ceiling behind the door.
            // Anchor previews to the public threshold for fading, fitting and slicing.
            return new Room(id, name, code, facing, depth, x, entrance.y - 1, z, w, 5, d, false);
        }
    }

    record Door(long parent, long child, int x, int y, int z, int dx, int dz,
                boolean narrow, boolean hidden) {
        // x,z are the center block of the child-side threshold.
        double cx() { return x + .5 - dx * .5; }
        double cz() { return z + .5 - dz * .5; }
        boolean touches(long id) { return parent == id || child == id; }
        long other(long id) { return child == id ? parent : child; }

        Room placeholder(boolean wall) {
            return new Room(child, wall ? "Hidden wall" : "Unknown room", "?", "", -1,
                    x + dx * 2 - 2, y - 1, z + dz * 2 - 2, 5, 5, 5, false);
        }
    }

    record Visible(Room room, Disclosure state, boolean inferred, boolean adjacent) {
        boolean elevationKnown() { return state == Disclosure.VISITED; }
        boolean showStairs() {
            return elevationKnown() && switch (room.code) {
                case "SPI", "SPI*", "STA", "FIV" -> true;
                default -> false;
            };
        }
    }

    record Exit(Door door, boolean frontier) {}
    record Layout(List<Visible> rooms, List<Exit> doors, Map<Long, List<Room>> overlaps,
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
                   boolean nativeMode) {
        Map<Long, Room> shown = new LinkedHashMap<>();
        Map<Long, Disclosure> state = new HashMap<>();
        Set<Long> adjacent = new HashSet<>();
        for (Door door : doors) {
            if (door.touches(current)) adjacent.add(door.other(current));
        }
        if (mode == Mode.FULL) {
            shown.putAll(rooms);
        } else if (nativeMode) {
            for (long id : entered) if (rooms.containsKey(id)) shown.put(id, rooms.get(id));
        } else {
            // Substitute *before* fitting, overlap detection, hit testing and label placement.
            // Even the failed placements have an incoming door with the original slot hash.
            state.putAll(view);
            view.forEach((id, grant) -> {
                if (grant == Disclosure.VISITED && rooms.containsKey(id)) shown.put(id, rooms.get(id));
            });
            for (Door door : doors) {
                Disclosure grant = view.get(door.child);
                if (grant == null || grant == Disclosure.VISITED || state.get(door.parent) != Disclosure.VISITED)
                    continue;
                if (grant == Disclosure.HIDDEN || grant == Disclosure.OBSCURED) {
                    shown.put(door.child, door.placeholder(grant == Disclosure.HIDDEN));
                } else if (rooms.containsKey(door.child)) {
                    shown.put(door.child, rooms.get(door.child).previewAt(door));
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
        for (Door door : doors) {
            if (!shown.containsKey(door.parent)) continue;
            Disclosure child = view.get(door.child);
            // Native has no public neighboring room descriptions, but still scores the
            // current thresholds. A full view can also label a failed hidden attempt.
            if (!shown.containsKey(door.child) && !(nativeMode && door.parent == current)
                    && !(mode == Mode.FULL && child == Disclosure.HIDDEN)) continue;
            // Only disclosed edges may be drawn. A frontier never reveals its own children.
            if (mode != Mode.FULL && !nativeMode && state.get(door.parent) != Disclosure.VISITED) continue;
            boolean frontier = !nativeMode && child != null && child != Disclosure.VISITED;
            if (child == Disclosure.HIDDEN && mode != Mode.FULL) {
                door = new Door(door.parent, door.child, door.x, door.y, door.z, door.dx, door.dz,
                        false, true);
            }
            exits.add(new Exit(door, frontier));
        }
        return new Layout(visible, exits, overlaps, left, top, right, bottom, low, high);
    }
}
