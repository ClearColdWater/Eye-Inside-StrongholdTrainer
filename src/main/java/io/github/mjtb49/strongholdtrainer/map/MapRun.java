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

import static io.github.mjtb49.strongholdtrainer.map.FloorPlan.*;

/** Copy generation data once. The render thread never walks the server's mutable path. */
public final class MapRun {
    static volatile MapRun active;
    private final StrongholdPath owner;
    final FloorPlan plan;
    private final Deque<Vec3d> trace = new ArrayDeque<>();
    private List<Vec3d> traceSnapshot;
    private volatile Visit visit = new Visit(42, Set.of());
    private volatile Observation observation = new Observation("", Map.of());
    private volatile Sample sample;
    private volatile NativePolicy policy;
    private record Observation(String environment, Map<Long, Disclosure> rooms) {}
    private record Visit(long current, Set<Long> entered) {}
    private record Sample(long token, BeliefDigest digest) {}
    record NativePolicy(long room, Map<Long, Double> values, Long choice) {}
    record Frame(Layout layout, long current, BeliefDigest digest, NativePolicy policy) {}

    // Only accessed by the render thread.
    Mode mode = Mode.EXPLORATION;
    private record Key(Mode mode, Visit visit, Observation observation, boolean nativeMode) {}
    private Key key;
    private Layout layout;

    private MapRun(StrongholdPath path) {
        owner = path;
        Map<Long, Room> rooms = new LinkedHashMap<>();
        List<Door> doors = new ArrayList<>();
        var tree = path.getTreeAccessor();
        int offset = ((StartAccessor) path.getStructureStart()).getYOffset();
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
                if (child == null) continue;
                BlockBox e = node.box;
                int dx = e.minX < b.minX ? -1 : e.minX > b.maxX ? 1 : 0;
                int dz = e.minZ < b.minZ ? -1 : e.minZ > b.maxZ ? 1 : 0;
                boolean narrow = node.pointer instanceof StrongholdGenerator.Piece p &&
                        (p.entryDoor == StrongholdGenerator.Piece.EntranceType.WOOD_DOOR ||
                         p.entryDoor == StrongholdGenerator.Piece.EntranceType.IRON_DOOR);
                doors.add(new Door(id, child, e.minX + Math.abs(dz), e.minY + offset,
                        e.minZ + Math.abs(dx), dx, dz, narrow, node.hiddenSlot >= 0));
            }
        }
        plan = new FloorPlan(rooms, doors);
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
        run.visit = new Visit(id, Set.copyOf(entered));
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

    private static String environment() {
        return OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
    }

    public static void observe(StrongholdPath path, Map<Long, Disclosure> view) {
        MapRun run = of(path);
        if (run != null) run.observation = new Observation(environment(), view);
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
        if (nativeMode || !known.environment.equals(environment())) known = new Observation("", Map.of());
        Key next = new Key(mode, position, known, nativeMode);
        if (!next.equals(key)) {
            layout = plan.project(mode, position.current, position.entered, known.rooms, nativeMode);
            key = next;
        }
        Sample last = sample;
        BeliefDigest estimates = !nativeMode && last != null && EyeInsideRuntime.get().isCurrentSample(last.token)
                ? last.digest : null;
        NativePolicy currentPolicy = policy;
        return new Frame(layout, position.current, estimates,
                nativeMode && currentPolicy != null && currentPolicy.room == position.current ? currentPolicy : null);
    }
}
