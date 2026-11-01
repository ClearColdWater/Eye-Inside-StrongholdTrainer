package io.github.mjtb49.strongholdtrainer.eyeinside;

import io.github.mjtb49.strongholdtrainer.api.StartAccessor;
import io.github.mjtb49.strongholdtrainer.api.StrongholdTreeAccessor;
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
    private final Runnable readyListener = this::onBackendReady;
    private final Set<Long> observed = new HashSet<>();
    private final Set<Long> portalBranch = new HashSet<>();
    private final Map<Long, Long> parentByHash = new HashMap<>();

    private StrongholdPath path;
    private BeliefDigest beliefDigest;
    private int processedHistorySize;
    private long syncedSessionGeneration = -1L;
    private boolean completed;
    private boolean initialized;
    private boolean beginInFlight;
    private boolean requestInFlight;
    private boolean failed;
    private boolean failureChatSent;
    private long pathGeneration;

    @Override
    public void attach(StrongholdPath path) {
        detach();
        this.path = path;
        this.pathGeneration++;
        this.processedHistorySize = 0;
        this.syncedSessionGeneration = -1L;
        this.completed = false;
        this.initialized = false;
        this.beginInFlight = false;
        this.requestInFlight = false;
        this.failed = false;
        this.failureChatSent = false;
        this.observed.clear();
        this.parentByHash.clear();
        this.portalBranch.clear();
        buildTreeMaps();
        path.addListener(this);
        EyeInsideRuntime.get().addReadyListener(readyListener);
        if (Pipeline.current() == Pipeline.EYE_INSIDE && path.getStart() == null) {
            renderer.clear();
        }
    }

    @Override
    public void detach() {
        if (path != null) {
            path.removeListener(this);
            path = null;
        }
        pathGeneration++;
        EyeInsideRuntime.get().removeReadyListener(readyListener);
        renderer.clear();
        observed.clear();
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

    @Override
    public void update(StrongholdPath.PathEvent event) {
        if (Pipeline.current() != Pipeline.EYE_INSIDE) {
            return;
        }
        if (event == StrongholdPath.PathEvent.PATH_COMPLETE) {
            synchronized (this) {
                completed = true;
                pathGeneration++;
                beginInFlight = false;
                requestInFlight = false;
                renderer.clear();
            }
            return;
        }
        if (event != StrongholdPath.PathEvent.PATH_UPDATE) {
            return;
        }
        synchronized (this) {
            if (path == null || path.getStart() == null || path.getLatest() == null
                    || completed || path.isFinished()) {
                renderer.clear();
                return;
            }
            EyeInsideRuntime runtime = EyeInsideRuntime.get();
            if (runtime.getSession() == null) {
                renderer.clear();
                return;
            }
            if (runtime.getSessionGeneration() != syncedSessionGeneration) {
                startNewSessionSync();
                return;
            }
            if (failed) {
                renderer.clear();
                return;
            }
            if (!initialized) {
                if (!beginInFlight) {
                    startNewSessionSync();
                }
                return;
            }
            processHistory();
        }
    }

    private void onBackendReady() {
        synchronized (this) {
            if (path == null || path.getStart() == null
                    || completed || path.isFinished()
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
        observed.clear();
        beliefDigest = null;
        initialized = false;
        beginInFlight = false;
        requestInFlight = false;
        failed = false;
        failureChatSent = false;

        if (historyReachedPortal()) {
            completed = true;
            processedHistorySize = path.getHistory().size();
            renderer.clear();
            return;
        }

        StartAccessor start = (StartAccessor) path.getStructureStart();
        beginInFlight = true;
        long generation = pathGeneration;
        runtime.begin(start.getWorldSeed(), start.getChunkX(), start.getChunkZ(),
                digest -> onBeginSuccess(generation, digest),
                error -> onBeginFailure(generation, error));
    }

    private void onBeginSuccess(long generation, BeliefDigest digest) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            beginInFlight = false;
            initialized = true;
            observed.add(ROOT_HASH);
            beliefDigest = digest;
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
            LOGGER.warn("Eye Inside begin failed: {} {}", error.error, error.getMessage());
            notifyFailure("Eye Inside begin failed (" + error.error + ").");
            renderer.clear();
        }
    }

    private void processHistory() {
        if (path == null || requestInFlight || failed || completed || path.isFinished()
                || Pipeline.current() != Pipeline.EYE_INSIDE) {
            return;
        }

        List<StrongholdPathEntry> history = path.getHistory();
        Set<Long> knownObserved = new HashSet<>(observed);
        List<Long> batch = new ArrayList<>();
        int batchEnd = processedHistorySize;
        int index = processedHistorySize;

        while (index < history.size()) {
            StrongholdPathEntry entry = history.get(index);
            if (entry.getCurrentPiece() instanceof StrongholdGenerator.PortalRoom) {
                completed = true;
                processedHistorySize = history.size();
                renderer.clear();
                return;
            }
            Long hash = hashOf(entry.getCurrentPiece());
            if (hash == null) {
                LOGGER.warn("Eye Inside room has no ancestry hash; hiding hints");
                renderer.clear();
                processedHistorySize = index + 1;
                index++;
                continue;
            }

            if (knownObserved.contains(hash)) {
                processedHistorySize = index + 1;
                index++;
                continue;
            }

            if (isFrontier(hash, knownObserved)) {
                batch.add(hash);
                knownObserved.add(hash);
                batchEnd = index + 1;
                index++;
                continue;
            }

            if (OptionTracker.getBoolean(OptionTracker.Option.ALLOW_WORMHOLES)) {
                List<Long> chain = new ArrayList<>();
                Long cursor = hash;
                while (cursor != null && !knownObserved.contains(cursor)) {
                    chain.add(cursor);
                    cursor = parentByHash.get(cursor);
                }
                Collections.reverse(chain);
                batch.addAll(chain);
                knownObserved.addAll(chain);
                batchEnd = index + 1;
                index++;
                continue;
            }

            if (batch.isEmpty()) {
                processedHistorySize = index + 1;
                index++;
                continue;
            }
            break;
        }

        if (batch.isEmpty()) {
            renderer.render(path, observed, beliefDigest, parentByHash, portalBranch);
            return;
        }

        requestInFlight = true;
        long generation = pathGeneration;
        final int end = batchEnd;
        EyeInsideRuntime.get().step(batch,
                digest -> onStepSuccess(generation, batch, end, digest),
                error -> onStepFailure(generation, end, error));
    }

    private void onStepSuccess(long generation, List<Long> batch, int end,
                               BeliefDigest digest) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            requestInFlight = false;
            observed.addAll(batch);
            beliefDigest = digest;
            processedHistorySize = end;
            renderer.render(path, observed, beliefDigest, parentByHash, portalBranch);
            processHistory();
        }
    }

    private void onStepFailure(long generation, int end, BackendException error) {
        synchronized (this) {
            if (path == null || generation != pathGeneration) {
                return;
            }
            requestInFlight = false;
            failed = true;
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

    private boolean isFrontier(long hash, Set<Long> knownObserved) {
        Long parent = parentByHash.get(hash);
        return parent != null && knownObserved.contains(parent) && !knownObserved.contains(hash);
    }

    private Long hashOf(StructurePiece piece) {
        if (path == null || path.getStart() == null || piece == null) {
            return null;
        }
        return ((StrongholdTreeAccessor) path.getStart()).getAncestryHash(piece);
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
                client.player.sendMessage(new LiteralText("[Eye Inside] ")
                        .formatted(Formatting.GOLD)
                        .append(new LiteralText(message).formatted(Formatting.RED)), false);
            }
        });
    }
}
