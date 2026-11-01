package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.mjtb49.strongholdtrainer.api.MinecraftServerAccessor;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.LiteralText;
import net.minecraft.util.Formatting;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class EyeInsideRuntime {
    private static final EyeInsideRuntime INSTANCE = new EyeInsideRuntime();
    private static final int MAX_RESTARTS = 5;
    private static final long[] RESTART_DELAYS_MS = {2000, 4000, 8000, 16000, 30000};
    private static final long STABLE_RESET_MS = 30000L;
    private static final Logger LOGGER = LogManager.getLogger();

    private final Path root = FabricLoader.getInstance().getGameDir().resolve(".eye_inside");
    private final String modVersion = FabricLoader.getInstance()
            .getModContainer("stronghold-trainer")
            .map(container -> container.getMetadata().getVersion().getFriendlyString())
            .orElse("unknown");
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "eye-inside-control");
                thread.setDaemon(true);
                return thread;
            });
    private final AtomicReference<BackendStatus> status =
            new AtomicReference<>(BackendStatus.notStarted());
    private final AtomicBoolean starting = new AtomicBoolean();
    private final AtomicLong generation = new AtomicLong();

    private volatile EyeInsideBackend backend;
    private volatile BackendCapabilities capabilities;
    private volatile EyeInsideSession session;
    private final AtomicLong sessionGeneration = new AtomicLong();
    private final List<Runnable> readyListeners = new CopyOnWriteArrayList<>();
    private volatile boolean initialized;
    private volatile boolean shuttingDown;
    private volatile int retryAttempt;
    private volatile long retryAtMillis;
    private volatile ScheduledFuture<?> retryFuture;
    private volatile boolean recovering;
    private volatile boolean hadCrash;

    private EyeInsideRuntime() {
    }

    public static EyeInsideRuntime get() {
        return INSTANCE;
    }

    public Path getRoot() {
        return root;
    }

    public BackendStatus getStatus() {
        return status.get();
    }

    public void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        Runtime.getRuntime().addShutdownHook(
                new Thread(this::shutdownBlocking, "eye-inside-shutdown"));
        if (Pipeline.current() == Pipeline.EYE_INSIDE) {
            ensureStarted(false);
        }
    }

    public void onPipelineChanged(Pipeline pipeline) {
        if (pipeline == Pipeline.EYE_INSIDE) {
            ensureStarted(true);
        } else {
            cancelRetry();
        }
        refreshRooms();
    }

    public void ensureStarted(boolean fromActivation) {
        synchronized (this) {
            if (shuttingDown) {
                return;
            }
            BackendStatus current = status.get();
            if (current.state == BackendState.READY || current.state == BackendState.STARTING
                    || starting.get()) {
                return;
            }
            if (current.state == BackendState.FAILED && current.retryAtMillis > 0) {
                if (!fromActivation) {
                    return;
                }
                cancelRetry();
            }
            startAttempt(false);
        }
    }

    private void startAttempt(boolean recovering) {
        if (shuttingDown) {
            return;
        }
        if (!starting.compareAndSet(false, true)) {
            return;
        }
        if (!recovering) {
            retryAttempt = 0;
        }
        this.recovering = recovering;
        retryAtMillis = 0;
        status.set(BackendStatus.starting());
        LOGGER.info("Eye Inside backend starting");
        long attemptGeneration = generation.incrementAndGet();
        scheduler.execute(() -> runStart(recovering, attemptGeneration));
    }

    private void runStart(boolean recovering, long attemptGeneration) {
        EyeInsideBackend attempt = null;
        try {
            closeBackend();
            EyeInsideConfig config = EyeInsideConfig.load(root);
            attempt = new EyeInsideBackend(config, modVersion, this::onBackendClosed);
            backend = attempt;
            BackendCapabilities newCapabilities = attempt.start();
            capabilities = newCapabilities;
            EyeInsideSession newSession = new EyeInsideSession(attempt);
            session = newSession;
            sessionGeneration.incrementAndGet();
            configureSelection(newCapabilities, newSession);
            status.set(BackendStatus.ready(newCapabilities.environmentCount,
                    attempt.getBackendVersion(), attempt.getLogFile()));
            boolean recovered = this.recovering;
            retryAtMillis = 0;
            this.recovering = false;
            hadCrash = false;
            starting.set(false);
            LOGGER.info("Eye Inside backend ready: {}", attempt.getBackendVersion());
            if (recovered && Pipeline.current() == Pipeline.EYE_INSIDE) {
                sendChat("Backend restarted.", Formatting.GREEN);
            }
            MinecraftClient.getInstance().execute(this::notifyReady);
            scheduler.schedule(() -> markStable(attemptGeneration),
                    STABLE_RESET_MS, TimeUnit.MILLISECONDS);
        } catch (BackendException e) {
            Path logFile = attempt == null ? null : attempt.getLogFile();
            closeBackend();
            starting.set(false);
            LOGGER.warn("Eye Inside backend start failed: {} {}", e.error, e.getMessage());
            if (recovering ? isRetryableCrash(e.error)
                    : isRetryableStartupFailure(e.error)) {
                scheduleRestart(e.error, e.getMessage(), logFile);
            } else {
                terminalFailure(e.error, e.getMessage(), logFile, recovering);
            }
        } catch (Exception e) {
            Path logFile = attempt == null ? null : attempt.getLogFile();
            closeBackend();
            starting.set(false);
            LOGGER.error("Eye Inside backend start crashed", e);
            terminalFailure(BackendError.INTERNAL, e.getMessage(), logFile, recovering);
        }
    }

    private void markStable(long attemptGeneration) {
        if (shuttingDown || generation.get() != attemptGeneration) {
            return;
        }
        if (status.get().state != BackendState.READY) {
            return;
        }
        retryAttempt = 0;
        hadCrash = false;
        LOGGER.info("Eye Inside backend stable; retry counter reset");
    }

    private void onBackendClosed() {
        scheduler.execute(() -> {
            if (shuttingDown) {
                return;
            }
            Path logFile = status.get().logFile;
            closeBackend();
            starting.set(false);
            refreshRooms();
            if (Pipeline.current() == Pipeline.NATIVE) {
                terminalFailure(BackendError.BACKEND_EXITED,
                        "backend connection closed", logFile, false);
                return;
            }
            scheduleRestart(BackendError.BACKEND_EXITED,
                    "backend connection closed", logFile);
        });
    }

    private void scheduleRestart(BackendError error, String detail, Path logFile) {
        if (shuttingDown) {
            return;
        }
        if (Pipeline.current() == Pipeline.NATIVE) {
            terminalFailure(error, detail, logFile, false);
            return;
        }
        if (retryAttempt >= MAX_RESTARTS) {
            terminalFailure(error, detail, logFile, true);
            return;
        }

        retryAttempt++;
        long delay = RESTART_DELAYS_MS[retryAttempt - 1];
        retryAtMillis = System.currentTimeMillis() + delay;
        status.set(BackendStatus.failed(error, detail, logFile, retryAttempt, retryAtMillis));
        hadCrash = true;
        LOGGER.warn("Eye Inside backend unavailable: {}; retrying in {} ms", error, delay);
        sendChat("Backend unavailable (" + error + "). Restarting in " + (delay / 1000)
                + "s (attempt " + retryAttempt + "/" + MAX_RESTARTS + ").", Formatting.RED);
        retryFuture = scheduler.schedule(() -> startAttempt(true), delay, TimeUnit.MILLISECONDS);
    }

    private void terminalFailure(BackendError error, String detail, Path logFile, boolean notify) {
        retryAtMillis = 0;
        status.set(BackendStatus.failed(error, detail, logFile, retryAttempt, 0));
        starting.set(false);
        LOGGER.warn("Eye Inside backend failed: {} {}", error, detail);
        if (!notify || !hadCrash) {
            return;
        }
        if (error == BackendError.BACKEND_EXITED) {
            sendChat("Backend keeps crashing. Auto-restart stopped after "
                    + MAX_RESTARTS + " attempts.", Formatting.RED);
        } else {
            sendChat("Backend restart failed (" + error + "). Auto-restart stopped.",
                    Formatting.RED);
        }
    }

    private void cancelRetry() {
        ScheduledFuture<?> future = retryFuture;
        if (future != null) {
            future.cancel(false);
            retryFuture = null;
        }
        retryAtMillis = 0;
        BackendStatus current = status.get();
        if (current.state == BackendState.FAILED && current.retryAtMillis > 0) {
            status.set(BackendStatus.failed(current.error, current.detail, current.logFile,
                    current.retryAttempt, 0));
        }
    }

    private void configureSelection(BackendCapabilities caps, EyeInsideSession target)
            throws BackendException {
        BackendCapabilities.Environment environment =
                caps.findEnvironment(OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT));
        if (environment == null) {
            environment = caps.defaultEnvironment();
        }
        if (environment == null) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "no Eye Inside environment available");
        }

        BackendCapabilities.Model model =
                environment.findModel(OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL));
        if (model == null || !model.available) {
            model = environment.defaultModel();
        }
        if (model == null) {
            throw new BackendException(BackendError.CAPABILITIES_INVALID,
                    "no model available for " + environment.id);
        }

        target.selectEnvironment(environment.id);
        target.selectModel(model.id);
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT,
                new JsonPrimitive(environment.id));
        OptionTracker.setOption(OptionTracker.Option.EYE_BELIEF_MODEL,
                new JsonPrimitive(model.id));
        OptionTracker.writeOptions();
    }

    private void notifyReady() {
        for (Runnable listener : readyListeners) {
            listener.run();
        }
        refreshRooms();
    }

    public void addReadyListener(Runnable listener) {
        readyListeners.add(listener);
        if (session != null && Pipeline.current() == Pipeline.EYE_INSIDE) {
            MinecraftClient.getInstance().execute(listener);
        }
    }

    public void removeReadyListener(Runnable listener) {
        readyListeners.remove(listener);
    }

    public BackendCapabilities getCapabilities() {
        return capabilities;
    }

    public EyeInsideSession getSession() {
        return session;
    }

    public long getSessionGeneration() {
        return sessionGeneration.get();
    }

    public void begin(long worldSeed, int chunkX, int chunkZ,
                      Consumer<BeliefDigest> onSuccess,
                      Consumer<BackendException> onFailure) {
        EyeInsideSession current = session;
        long currentGeneration = sessionGeneration.get();
        if (current == null) {
            MinecraftClient.getInstance().execute(() -> onFailure.accept(new BackendException(
                    BackendError.IO_ERROR, "Eye Inside session is not ready")));
            return;
        }
        scheduler.execute(() -> {
            try {
                String environmentId = OptionTracker.getString(
                        OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
                String modelId = OptionTracker.getString(
                        OptionTracker.Option.EYE_BELIEF_MODEL);
                current.selectEnvironment(environmentId);
                current.selectModel(modelId);
                JsonObject config = EyeInsideSettings.buildConfigPayload(
                        capabilities, environmentId, modelId);
                BeliefDigest digest = current.begin(worldSeed, chunkX, chunkZ, config);
                MinecraftClient.getInstance().execute(() -> {
                    if (session == current && sessionGeneration.get() == currentGeneration) {
                        onSuccess.accept(digest);
                    }
                });
            } catch (BackendException e) {
                MinecraftClient.getInstance().execute(() -> {
                    if (session == current && sessionGeneration.get() == currentGeneration) {
                        onFailure.accept(e);
                    }
                });
            }
        });
    }

    public void step(List<Long> actionFrontiers,
                     Consumer<BeliefDigest> onSuccess,
                     Consumer<BackendException> onFailure) {
        EyeInsideSession current = session;
        long currentGeneration = sessionGeneration.get();
        if (current == null) {
            MinecraftClient.getInstance().execute(() -> onFailure.accept(new BackendException(
                    BackendError.IO_ERROR, "Eye Inside session is not ready")));
            return;
        }
        scheduler.execute(() -> {
            try {
                BeliefDigest digest = current.step(actionFrontiers);
                MinecraftClient.getInstance().execute(() -> {
                    if (session == current && sessionGeneration.get() == currentGeneration) {
                        onSuccess.accept(digest);
                    }
                });
            } catch (BackendException e) {
                MinecraftClient.getInstance().execute(() -> {
                    if (session == current && sessionGeneration.get() == currentGeneration) {
                        onFailure.accept(e);
                    }
                });
            }
        });
    }

    public void selectModel(String model) {
        OptionTracker.setOption(OptionTracker.Option.EYE_BELIEF_MODEL,
                new JsonPrimitive(model));
        OptionTracker.writeOptions();
        EyeInsideSession current = session;
        if (current == null) {
            refreshRooms();
            return;
        }
        scheduler.execute(() -> {
            try {
                current.selectModel(model);
                refreshRooms();
            } catch (BackendException e) {
                LOGGER.warn("Eye Inside model selection failed: {}", e.getMessage());
            }
        });
    }

    public void selectEnvironment(String environment) {
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT,
                new JsonPrimitive(environment));
        OptionTracker.writeOptions();
        sessionGeneration.incrementAndGet();
        refreshRooms();
    }

    public void configure() {
        EyeInsideSession current = session;
        if (current == null) {
            refreshRooms();
            return;
        }
        String environmentId = OptionTracker.getString(
                OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
        String modelId = OptionTracker.getString(
                OptionTracker.Option.EYE_BELIEF_MODEL);
        JsonObject config = EyeInsideSettings.buildConfigPayload(
                capabilities, environmentId, modelId);
        scheduler.execute(() -> {
            try {
                current.configure(config);
                refreshRooms();
            } catch (BackendException e) {
                LOGGER.warn("Eye Inside configure failed: {}", e.getMessage());
            }
        });
    }

    public void refreshRooms() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getServer() != null) {
            ((MinecraftServerAccessor) client.getServer()).refreshRooms();
        }
    }

    private void closeBackend() {
        EyeInsideBackend current = backend;
        backend = null;
        session = null;
        capabilities = null;
        sessionGeneration.incrementAndGet();
        if (current != null) {
            current.close();
        }
    }

    public void shutdownBlocking() {
        shuttingDown = true;
        cancelRetry();
        closeBackend();
        scheduler.shutdownNow();
    }

    private static boolean isRetryableStartupFailure(BackendError error) {
        return error == BackendError.STARTUP_TIMEOUT
                || error == BackendError.REQUEST_TIMEOUT
                || error == BackendError.IO_ERROR
                || error == BackendError.CONNECTION_FAILED;
    }

    private static boolean isRetryableCrash(BackendError error) {
        return isRetryableStartupFailure(error)
                || error == BackendError.BACKEND_EXITED;
    }

    private static void sendChat(String message, Formatting color) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            if (client.player != null) {
                client.player.sendMessage(new LiteralText("[Eye Inside] ")
                        .formatted(Formatting.GOLD)
                        .append(new LiteralText(message).formatted(color)), false);
            }
        });
    }
}
