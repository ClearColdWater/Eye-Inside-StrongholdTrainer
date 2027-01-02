package io.github.mjtb49.strongholdtrainer.map;

import io.github.mjtb49.strongholdtrainer.api.EntranceAccessor;
import io.github.mjtb49.strongholdtrainer.api.StartAccessor;
import io.github.mjtb49.strongholdtrainer.api.StrongholdTreeAccessor;
import io.github.mjtb49.strongholdtrainer.eyeinside.BeliefDigest;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideRuntime;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSession.Disclosure;
import io.github.mjtb49.strongholdtrainer.eyeinside.Pipeline;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPath;
import io.github.mjtb49.strongholdtrainer.util.EntryNode;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import io.github.mjtb49.strongholdtrainer.util.RoomFormatter;
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.Vec3d;

import java.util.*;
import net.minecraft.block.DoorBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSession.Event;

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;

/** Copy generation data once. The render thread never walks the server's mutable path. */
public final class MapRun {
    static volatile MapRun active;
    private final StrongholdPath owner;
    final FloorPlan plan;
    final long worldSeed;
    // Failed generation still leaves a doorway. Keep those anchors out of the normal map.
    final List<Door> failedAttempts;
    // Written by the integrated server. The client reads immutable snapshots only.
    private final List<Event> events = new ArrayList<>();
    // Confirmed events may contain inferred ancestors and omit skipped jumps.
    private final List<Event> applied = new ArrayList<>();
    record Report(List<Event> raw, List<Event> applied, Map<Long, Disclosure> rooms) {}
    synchronized Report report() {
        return new Report(List.copyOf(events), List.copyOf(applied), observation.rooms);
    }
    private final Map<Long, String> panels = new HashMap<>();
    private final Set<Long> broken = new HashSet<>();
    private final Map<Long, Integer> walls = new HashMap<>();
    private final List<Door> watched = new ArrayList<>();
    private final Deque<Vec3d> trace = new ArrayDeque<>();
    private List<Vec3d> traceSnapshot;
    private volatile Visit visit = new Visit(42, Set.of());
    private volatile Observation observation = new Observation("", Map.of(), Set.of());
    private volatile Sample sample;
    private volatile NativePolicy policy;
    private record Observation(String environment, Map<Long, Disclosure> rooms, Set<Long> frontiers) {}
    private record Visit(long current, Set<Long> entered) {}
    private record Sample(long token, BeliefDigest digest) {}
    record NativePolicy(long room, Map<Long, Double> values, Long choice) {}
    record Frame(Layout layout, long current, Set<Long> frontiers, BeliefDigest digest, NativePolicy policy) {}

    // Only accessed by the render thread.
    Mode mode = Mode.EXPLORATION;
    private record Key(Mode mode, Visit visit, Observation observation, boolean nativeMode) {}
    private Key key;
    private Layout layout;

    private MapRun(StrongholdPath path) {
        owner = path;
        Map<Long, Room> rooms = new LinkedHashMap<>();
        List<Door> doors = new ArrayList<>();
        List<Door> failed = new ArrayList<>();
        var tree = path.getTreeAccessor();
        StartAccessor structure = (StartAccessor) path.getStructureStart();
        int offset = structure.getYOffset();
        worldSeed = structure.getWorldSeed();
        for (StructurePiece piece : path.getStructureStart().getChildren()) {
            Long id = tree.getAncestryHash(piece);
            if (id == null) continue;
            BlockBox b = piece.getBoundingBox();
            String name = RoomFormatter.getStrongholdPieceAsString(piece.getClass());
            String code = switch (name == null ? "" : name) {
                case "Start" -> "SPI*";
                case "SpiralStaircase" -> "SPI";
                case "LeftTurn" -> "LEF";
                case "RightTurn" -> "RIG";
                case "FiveWayCrossing" -> "FIV";
                case "ChestCorridor" -> "CHE";
                case "PrisonHall" -> "PRI";
                case "SquareRoom" -> "SQU";
                case "SmallCorridor" -> "SMA";
                case "PortalRoom" -> "POR";
                case "Library" -> "LIB";
                case "Stairs" -> "STA";
                default -> "COR";
            };
            rooms.put(id, new Room(id, name == null ? "Room" : name, code,
                    String.valueOf(piece.getFacing()), piece.getLength(), b.minX, b.minY, b.minZ,
                    b.maxX - b.minX + 1, b.maxY - b.minY + 1, b.maxZ - b.minZ + 1,
                    piece instanceof StrongholdGenerator.SquareRoom square && square.roomType == 2));
            for (EntryNode node : ((EntranceAccessor) piece).getEntrances()) {
                if (node.type != EntryNode.Type.FORWARDS) continue;
                Long child = node.pointer == null ? null : tree.getAncestryHash(node.pointer);
                if (node.hiddenSlot >= 0) child = StrongholdTreeAccessor.childHash(id, node.hiddenSlot);
                BlockBox e = node.box;
                int dx = e.minX < b.minX ? -1 : e.minX > b.maxX ? 1 : 0;
                int dz = e.minZ < b.minZ ? -1 : e.minZ > b.maxZ ? 1 : 0;
                boolean narrow = node.pointer instanceof StrongholdGenerator.Piece p &&
                        (p.entryDoor == StrongholdGenerator.Piece.EntranceType.WOOD_DOOR ||
                         p.entryDoor == StrongholdGenerator.Piece.EntranceType.IRON_DOOR);
                (child == null ? failed : doors).add(new Door(id, child == null ? 0L : child, e.minX + Math.abs(dz), e.minY + offset,
                        e.minZ + Math.abs(dx), dx, dz, narrow, node.hiddenSlot >= 0));
            }
        }
        for (Door d : doors) if (d.narrow() || d.hidden()) watched.add(d);
        // A failed non-hidden attempt may remain unresolved at long range.
        for (Door d : failed) {
            for (var slot : SightScan.frames(rooms.get(d.parent()), List.of(d))) {
                if (slot.door() == null) continue;
                long hash = StrongholdTreeAccessor.childHash(d.parent(), slot.index());
                doors.add(new Door(d.parent(), hash, d.x(), d.y(), d.z(), d.dx(), d.dz(), false, false));
                break;
            }
        }
        plan = new FloorPlan(rooms, doors);
        failedAttempts = List.copyOf(failed);
    }

    public static void start(StrongholdPath path) {
        active = path.getStart() == null ? null : new MapRun(path);
    }

    private static MapRun of(StrongholdPath path) {
        MapRun run = active;
        return run != null && run.owner == path ? run : null;
    }

    public static void end(StrongholdPath path) {
        if (of(path) != null) active = null;
    }

    public static void visit(StrongholdPath path) {
        MapRun run = of(path);
        if (run == null || path.getLatest() == null) return;
        Long id = path.getTreeAccessor().getAncestryHash(path.getLatest().getCurrentPiece());
        if (id == null || (run.visit.current == id && run.visit.entered.contains(id))) return;
        Set<Long> entered = new HashSet<>(run.visit.entered);
        entered.add(id);
        // Keep re-entries in the raw timeline. A jump that was skipped without
        // Allow Wormholes may become reachable on a later, normal visit.
        if (id != 42L) run.append(new Event("ENTER", id));
        run.visit = new Visit(id, Set.copyOf(entered));
    }

    private synchronized void append(Event event) { events.add(event); }

    public static List<Event> history(StrongholdPath path) {
        MapRun run = of(path);
        if (run == null) return List.of();
        synchronized (run) { return List.copyOf(run.events); }
    }

    public static Long parentOfDoor(StrongholdPath path, long hash) {
        MapRun run = of(path);
        if (run != null) for (Door d : run.watched) if (d.child() == hash) return d.parent();
        return null;
    }

    public static boolean disclosed(StrongholdPath path, long hash) {
        MapRun run = of(path);
        return run != null && run.observation.rooms.containsKey(hash);
    }

    /** Poll the authoritative block states before the tick reports ENTER.
     * The first sample establishes a baseline, including any natural holes. */
    public static boolean changes(StrongholdPath path, ServerWorld world) {
        MapRun run = of(path);
        if (run == null) return false;
        boolean changed = false;
        watch: for (Door d : run.watched) {
            if (!run.visit.entered.contains(d.parent()) && d.parent() != 42L) continue;
            BlockPos pos = new BlockPos(d.x(), d.y(), d.z());
            if (!world.isChunkLoaded(pos)) continue;
            if (d.hidden() && !run.broken.contains(d.child())) {
                BlockPos center = pos.add(-d.dx(), 1, -d.dz());
                int mask = 0;
                for (int offset=-1; offset<=1; ++offset) {
                    BlockPos block = center.add(offset*d.dz(), 0, offset*d.dx());
                    if (!world.isChunkLoaded(block)) continue watch;
                    if (world.getBlockState(block).getMaterial().blocksMovement()) mask |= 1 << (offset+1);
                }
                Integer previous = run.walls.put(d.child(), mask);
                if (previous != null && (previous & ~mask) != 0 && !run.visit.entered.contains(d.child())) {
                    run.broken.add(d.child());
                    run.append(new Event("BREAK_HIDDEN_WALL", d.child()));
                    changed = true;
                } else if (!run.visit.entered.contains(d.child())) continue;
            }
            if (!d.narrow()) continue;
            var state = world.getBlockState(pos);
            String kind = !(state.getBlock() instanceof DoorBlock) ? "REMOVE"
                    : state.get(DoorBlock.OPEN) ? "OPEN" : "CLOSE";
            String previous = run.panels.put(d.child(), kind);
            if ((previous == null ? "CLOSE" : previous).equals(kind)) continue;
            if (previous == null && kind.equals("REMOVE")) continue;
            run.append(new Event(kind, d.child()));
            changed = true;
        }
        return changed;
    }

    public static void trace(StrongholdPath path, Vec3d point) {
        MapRun run = of(path);
        if (run == null) return;
        synchronized (run.trace) {
            // Independent of the 3D Player Trace setting.
            if (run.trace.isEmpty() || run.trace.getLast().squaredDistanceTo(point) > .04) {
                if (run.trace.size() >= 6000) run.trace.removeFirst();
                run.trace.addLast(point);
                run.traceSnapshot = null;
            }
        }
    }

    List<Vec3d> tracePoints() {
        synchronized (trace) {
            if (traceSnapshot == null) traceSnapshot = List.copyOf(trace);
            return traceSnapshot;
        }
    }

    List<Event> events() { return history(owner); }
    long currentRoom() { return visit.current; }
    Map<Long, Disclosure> grants() { return observation.rooms; }
    int chunkX() { return ((StartAccessor) owner.getStructureStart()).getChunkX(); }
    int chunkZ() { return ((StartAccessor) owner.getStructureStart()).getChunkZ(); }

    private static String environment() {
        return OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
    }

    public static void observe(StrongholdPath path, Map<Long, Disclosure> view,
                               Set<Long> frontiers, List<Event> batch) {
        MapRun run = of(path);
        if (run == null) return;
        synchronized (run) {
            if (batch == null) run.applied.clear();
            else run.applied.addAll(batch);
            run.observation = new Observation(environment(), view, frontiers);
            if (view.isEmpty()) run.sample = null;
        }
    }

    public static void sample(StrongholdPath path, long token, BeliefDigest digest) {
        MapRun run = of(path);
        if (run != null) run.sample = new Sample(token, digest);
    }

    public static void nativePolicy(StrongholdPath path, Map<StructurePiece, Double> weights, StructurePiece chosen) {
        MapRun run = of(path);
        if (run == null) return;
        var tree = path.getTreeAccessor();
        Long current = tree.getAncestryHash(path.getLatest().getCurrentPiece());
        if (current == null) return;
        Map<Long, Double> values = new HashMap<>();
        weights.forEach((piece, value) -> {
            Long id = tree.getAncestryHash(piece);
            if (id != null && Double.isFinite(value)) values.put(id, value);
        });
        run.policy = new NativePolicy(current, Map.copyOf(values), tree.getAncestryHash(chosen));
    }

    Frame frame() {
        boolean nativeMode = Pipeline.current() == Pipeline.NATIVE;
        Visit position = visit;
        Observation known = observation;
        if (nativeMode || !known.environment.equals(environment())) known = new Observation("", Map.of(), Set.of());
        Key next = new Key(mode, position, known, nativeMode);
        if (!next.equals(key)) {
            layout = plan.project(mode, position.current, position.entered, known.rooms, known.frontiers, nativeMode);
            key = next;
        }
        Sample last = sample;
        BeliefDigest estimates = !nativeMode && last != null && EyeInsideRuntime.get().isCurrentSample(last.token)
                ? last.digest : null;
        NativePolicy currentPolicy = policy;
        return new Frame(layout, position.current, known.frontiers, estimates,
                nativeMode && currentPolicy != null && currentPolicy.room == position.current ? currentPolicy : null);
    }
}
