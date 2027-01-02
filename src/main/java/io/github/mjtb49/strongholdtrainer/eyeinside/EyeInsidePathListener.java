package io.github.mjtb49.strongholdtrainer.eyeinside;

import io.github.mjtb49.strongholdtrainer.api.StartAccessor;
import io.github.mjtb49.strongholdtrainer.api.StrongholdTreeAccessor;
import io.github.mjtb49.strongholdtrainer.map.MapRun;
import io.github.mjtb49.strongholdtrainer.eyeinside.EyeInsideSession.Event;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPath;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPathEntry;
import io.github.mjtb49.strongholdtrainer.path.StrongholdPathListener;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.structure.StrongholdGenerator;
import net.minecraft.structure.StructurePiece;
import net.minecraft.text.LiteralText;
import net.minecraft.util.Formatting;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EyeInsidePathListener implements StrongholdPathListener {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final long ROOT_HASH = 42L;

    private final EyeInsideDoorRenderer renderer = new EyeInsideDoorRenderer();
    // Only acknowledged ENTER events plus the root. Remote observations live in the map snapshot.
    private final Set<Long> entered = new HashSet<>();
    private final Set<Long> portalBranch = new HashSet<>();
    private final Map<Long, Long> parentByHash = new HashMap<>();

    private StrongholdPath path;
    private BeliefDigest beliefDigest;
    private int processedHistorySize;
    private long syncedSessionGeneration = -1L;
    private boolean completed;
    private boolean outside;
    private boolean initialized;
    private boolean beginInFlight;
    private boolean requestInFlight;
    private boolean failed;
    private boolean failureChatSent;
    private long pathGeneration;

    @Override
    public synchronized void attach(StrongholdPath path) {
        detach();
        this.path = path;
        this.pathGeneration++;
        this.processedHistorySize = 0;
        this.syncedSessionGeneration = -1L;
        this.completed = false;
        this.outside = false;
        this.initialized = false;
        this.beginInFlight = false;
        this.requestInFlight = false;
        this.failed = false;
        this.failureChatSent = false;
        this.entered.clear();
        this.parentByHash.clear();
        this.portalBranch.clear();
        buildTreeMaps();
        MapRun.start(path);
        path.addListener(this);
        EyeInsideRuntime.get().attachPath(this);
        if (Pipeline.current() == Pipeline.EYE_INSIDE && path.getStart() == null) {
            renderer.clear();
        }
    }

    @Override
    public synchronized void detach() {
        if (path != null) {
            MapRun.end(path);
            path.removeListener(this);
            path = null;
            EyeInsideRuntime.get().detachPath(this);
        }
        pathGeneration++;
        if (Pipeline.current() == Pipeline.EYE_INSIDE) renderer.clear();
        entered.clear();
        parentByHash.clear();
        portalBranch.clear();
        beliefDigest = null;
        syncedSessionGeneration = -1L;
        completed = false;
        initialized = false;
        beginInFlight = false;
        requestInFlight = false;
        failed = false;
    }

    synchronized void suspend() {
        pathGeneration++;
        syncedSessionGeneration = -1L;
        initialized = beginInFlight = requestInFlight = false;
        beliefDigest = null;
        renderer.clear();
        EyeInsideRuntime.get().stop();
    }

    private void finish() {
        if (!completed) {
            completed = true;
            suspend();
        }
    }

    @Override
    public synchronized void update(StrongholdPath.PathEvent event) {
        if (event == StrongholdPath.PathEvent.PATH_UPDATE) MapRun.visit(path);
        if (Pipeline.current() != Pipeline.EYE_INSIDE) {
            return;
        }
        if (path == null || completed) return;
        if (event == StrongholdPath.PathEvent.PATH_COMPLETE || path.isFinished()) {
            finish();
            return;
        }
        if (event == StrongholdPath.PathEvent.OUTSIDE_TICK) {
            if (!outside) {
                outside = true;
                suspend();
            }
            return;
        }
        if (event != StrongholdPath.PathEvent.PATH_UPDATE
                && !(outside && event == StrongholdPath.PathEvent.PATH_TICK)) return;
        outside = false;
        if (path.getStart() == null || path.getLatest() == null) {
            renderer.clear();
            return;
        }
        if (EyeInsideSettings.stopAtPortal() && path.getLatest().getCurrentPiece() instanceof StrongholdGenerator.PortalRoom) {
            finish();
            return;
        }
        EyeInsideRuntime runtime = EyeInsideRuntime.get();
        if (runtime.getSession() == null) {
            renderer.clear();
        } else if (runtime.getSessionGeneration() != syncedSessionGeneration) {
            startNewSessionSync();
        } else if (failed) {
            renderer.clear();
        } else if (!initialized) {
            if (!beginInFlight) startNewSessionSync();
        } else {
            processHistory();
        }
    }

    void onBackendReady() {
        synchronized (this) {
            if (path == null || path.getStart() == null
                    || outside || completed || path.isFinished()
                    || Pipeline.current() != Pipeline.EYE_INSIDE) {
                return;
            }
            EyeInsideRuntime runtime = EyeInsideRuntime.get();
            if (runtime.getSession() == null) {
                return;
            }
            if (runtime.getSessionGeneration() != syncedSessionGeneration
                    || (!initialized && !beginInFlight && !failed)) {
                startNewSessionSync();
            }
        }
    }

    private void startNewSessionSync() {
        EyeInsideRuntime runtime = EyeInsideRuntime.get();
        syncedSessionGeneration = runtime.getSessionGeneration();
        pathGeneration++;
        processedHistorySize = 0;
        entered.clear();
        beliefDigest = null;
        renderer.clear();
        initialized = false;
        beginInFlight = false;
        requestInFlight = false;
        failed = false;
        failureChatSent = false;

        MapRun.observe(path, Map.of(), Set.of(), null);
        if (historyReachedPortal()) {
            finish();
            processedHistorySize = path.getHistory().size();
            return;
        }

        StartAccessor start = (StartAccessor) path.getStructureStart();
        beginInFlight = true;
        long generation = pathGeneration;
        runtime.begin(start.getWorldSeed(), start.getChunkX(), start.getChunkZ(),
                update -> onBeginSuccess(generation, update),
                error -> onBeginFailure(generation, error));
    }

    private void onBeginSuccess(long generation, EyeInsideSession.Update update) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            beginInFlight = false;
            initialized = true;
            entered.add(ROOT_HASH);
            MapRun.observe(path, update.mapView, update.mapFrontiers, null);
            processHistory();
        }
    }

    private void onBeginFailure(long generation, BackendException error) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            beginInFlight = false;
            failed = true;
            EyeInsideRuntime.get().stop();
            LOGGER.warn("Eye Inside begin failed: {} {}", error.error, error.getMessage());
            notifyFailure("Eye Inside begin failed (" + error.error + ").");
            renderer.clear();
        }
    }

    public synchronized void checkDoors(net.minecraft.server.world.ServerWorld world) {
        if (path != null && !completed && MapRun.changes(path, world) && initialized && !outside
                && EyeInsideSettings.farSighted()) processHistory();
    }

    private void processHistory() {
        if (path == null || requestInFlight || failed || completed || path.isFinished()
                || Pipeline.current() != Pipeline.EYE_INSIDE) {
            return;
        }

        List<Event> history = MapRun.history(path);
        Set<Long> enteredThroughBatch = new HashSet<>(entered);
        List<Event> batch = new ArrayList<>();
        boolean far = EyeInsideSettings.farSighted();
        for (int index = processedHistorySize; index < history.size(); index++) {
            Event event = history.get(index);
            long hash = event.hash();
            if (!event.kind().equals("ENTER")) {
                if (far && enteredThroughBatch.contains(MapRun.parentOfDoor(path,hash)) &&
                        (!event.kind().equals("BREAK_HIDDEN_WALL") || !enteredThroughBatch.contains(hash)))
                    batch.add(event);
                continue;
            }
            if (enteredThroughBatch.contains(hash)) continue;
            if (hasEnteredParent(hash, enteredThroughBatch)) {
                batch.add(event);
                enteredThroughBatch.add(hash);
            } else if (OptionTracker.getBoolean(OptionTracker.Option.ALLOW_WORMHOLES)) {
                List<Long> chain = new ArrayList<>();
                Long cursor = hash;
                while (cursor != null && !enteredThroughBatch.contains(cursor)) {
                    chain.add(cursor);
                    cursor = parentByHash.get(cursor);
                }
                Collections.reverse(chain);
                for (long id : chain) batch.add(new Event("ENTER", id));
                enteredThroughBatch.addAll(chain);
            }
        }
        if (batch.isEmpty()) {
            processedHistorySize = history.size();
            renderer.render(path, entered, beliefDigest, parentByHash, portalBranch);
            return;
        }

        requestInFlight = true;
        beliefDigest = null;
        renderer.clear();
        long generation = pathGeneration;
        final int end = history.size();
        EyeInsideRuntime.get().events(batch,
                update -> onStepSuccess(generation, batch, end, update),
                error -> onStepFailure(generation, end, error));
    }

    private void onStepSuccess(long generation, List<Event> batch, int end, EyeInsideSession.Update update) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            requestInFlight = false;
            for (Event event : batch) if (event.kind().equals("ENTER")) entered.add(event.hash());
            MapRun.observe(path, update.mapView, update.mapFrontiers, batch);
            processedHistorySize = end;
            processHistory();
        }
    }

    synchronized void onSample(long token, BeliefDigest digest, boolean polling) {
        EyeInsideRuntime runtime = EyeInsideRuntime.get();
        if (path == null || outside || failed || completed || path.isFinished()
                || !initialized || requestInFlight || !runtime.isCurrentSample(token)
                || syncedSessionGeneration != runtime.getSessionGeneration()) return;
        if (polling && (digest == beliefDigest || (digest != null && beliefDigest != null
                && digest.runs == beliefDigest.runs
                && java.util.Objects.equals(digest.error, beliefDigest.error)))) return;
        beliefDigest = digest;
        MapRun.sample(path, token, digest);
        renderer.render(path, entered, digest, parentByHash, portalBranch);
    }

    private void onStepFailure(long generation, int end, BackendException error) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            requestInFlight = false;
            failed = true;
            EyeInsideRuntime.get().stop();
            processedHistorySize = end;
            LOGGER.warn("Eye Inside step failed: {} {}", error.error, error.getMessage());
            notifyFailure("Eye Inside step failed (" + error.error + ").");
            renderer.clear();
        }
    }

    private boolean historyReachedPortal() {
        if (path == null) {
            return false;
        }
        if (!EyeInsideSettings.stopAtPortal()) return false;
        if (path.isFinished()) {
            return true;
        }
        for (StrongholdPathEntry entry : path.getHistory()) {
            if (entry.getCurrentPiece() instanceof StrongholdGenerator.PortalRoom) {
                return true;
            }
        }
        return false;
    }

    private boolean hasEnteredParent(long hash, Set<Long> enteredThroughBatch) {
        Long parent = parentByHash.get(hash);
        return parent != null && enteredThroughBatch.contains(parent);
    }

    private void buildTreeMaps() {
        if (path == null || path.getStart() == null) {
            return;
        }
        StrongholdTreeAccessor tree = (StrongholdTreeAccessor) path.getStart();
        for (Map.Entry<StructurePiece, StructurePiece> entry
                : tree.getParents().entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            Long childHash = tree.getAncestryHash(entry.getKey());
            Long parentHash = tree.getAncestryHash(entry.getValue());
            if (childHash != null && parentHash != null) {
                parentByHash.put(childHash, parentHash);
            }
        }

        for (StructurePiece piece : path.getStructureStart().getChildren()) {
            if (!(piece instanceof StrongholdGenerator.PortalRoom)) {
                continue;
            }
            Long hash = tree.getAncestryHash(piece);
            while (hash != null && portalBranch.add(hash)) {
                hash = parentByHash.get(hash);
            }
            break;
        }
    }

    private void notifyFailure(String message) {
        if (failureChatSent) {
            return;
        }
        failureChatSent = true;
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            if (client.player != null) {
                client.player.sendMessage(new LiteralText("[Eye Inside Next] ")
                        .formatted(Formatting.GOLD)
                        .append(new LiteralText(message).formatted(Formatting.RED)), false);
            }
        });
    }
}
