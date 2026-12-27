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
    private static final long POLL_MS = 100L;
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
    private final AtomicLong sampleGeneration = new AtomicLong();
    private volatile EyeInsidePathListener pathListener;
    private volatile boolean observing;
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
            if (session != null) notifyReady();
        } else {
            cancelRetry();
            EyeInsidePathListener listener = pathListener;
            if (listener != null) listener.suspend();
            else stop();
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
            EyeInsideSession newSession = new EyeInsideSession(attempt);
            configureSelection(newCapabilities, newSession);
            capabilities = newCapabilities;
            sessionGeneration.incrementAndGet();
            session = newSession;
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
        target.configure(EyeInsideSettings.buildConfigPayload(caps, environment.id, model.id));
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT,
                new JsonPrimitive(environment.id));
        OptionTracker.setOption(OptionTracker.Option.EYE_BELIEF_MODEL,
                new JsonPrimitive(model.id));
        OptionTracker.writeOptions();
    }

    private void notifyReady() {
        EyeInsidePathListener listener = pathListener;
        if (listener != null) listener.onBackendReady();
        refreshRooms();
    }

    void attachPath(EyeInsidePathListener listener) {
        pathListener = listener;
        if (session != null && Pipeline.current() == Pipeline.EYE_INSIDE) {
            MinecraftClient.getInstance().execute(listener::onBackendReady);
        }
    }

    void detachPath(EyeInsidePathListener listener) {
        if (pathListener == listener) {
            pathListener = null;
            stop();
        }
    }

    public void onWorldLeave() {
        EyeInsidePathListener listener = pathListener;
        if (listener != null) listener.detach();
        else stop();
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

    @FunctionalInterface
    private interface Request<T> {
        T execute(EyeInsideSession target) throws BackendException;
    }

    // The wire has no request IDs. All IO, including UI previews and poll,
    // uses one executor. Never block the client or server tick on a reply.
    private <T> void request(Request<T> action, Consumer<T> success,
                             Consumer<BackendException> failure) {
        EyeInsideSession target = session;
        long generation = sessionGeneration.get();
        if (shuttingDown) return;
        if (target == null) {
            MinecraftClient.getInstance().execute(() -> failure.accept(new BackendException(
                    BackendError.IO_ERROR, "Eye Inside session is not ready")));
            return;
        }
        scheduler.execute(() -> {
            if (target != session || generation != sessionGeneration.get()) return;
            try {
                T result = action.execute(target);
                MinecraftClient.getInstance().execute(() -> {
                    if (target == session && generation == sessionGeneration.get()) {
                        success.accept(result);
                    }
                });
            } catch (BackendException | RuntimeException error) {
                BackendException cause = error instanceof BackendException ? (BackendException) error
                        : new BackendException(BackendError.INTERNAL, error.getMessage(), error);
                MinecraftClient.getInstance().execute(() -> {
                    if (target == session && generation == sessionGeneration.get()) {
                        failure.accept(cause);
                    }
                });
            }
        });
    }

    // A pending step must still be acknowledged after an unrelated configure.
    // Only its sampling result is obsolete. Replay is reserved for a new session.
    private synchronized void sampleRequest(Request<EyeInsideSession.Update> action,
                                            Runnable accepted, Consumer<BackendException> failure) {
        long token = sampleGeneration.incrementAndGet();
        request(action, update -> {
            accepted.run();
            publish(token, update, false);
        }, failure);
    }

    boolean isCurrentSample(long token) {
        return observing && sampleGeneration.get() == token && !shuttingDown
                && session != null && Pipeline.current() == Pipeline.EYE_INSIDE;
    }

    private void publish(long token, EyeInsideSession.Update update, boolean polling) {
        if (!isCurrentSample(token)) return;
        EyeInsidePathListener listener = pathListener;
        if (listener != null) listener.onSample(token, update.digest, polling);
        if (update.running) {
            // Schedule the next poll only after this reply reached Minecraft.
            // At most one is pending even when a frame takes a long time.
            scheduler.schedule(() -> poll(token), POLL_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void poll(long token) {
        if (!isCurrentSample(token)) return;
        request(EyeInsideSession::poll, update -> publish(token, update, true), error -> {
            if (isCurrentSample(token)) reportFailure("poll", error);
        });
    }

    public synchronized void begin(long worldSeed, int chunkX, int chunkZ,
                                   Runnable accepted, Consumer<BackendException> failure) {
        String environment = OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT);
        String model = OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL);
        JsonObject config = EyeInsideSettings.buildConfigPayload(capabilities, environment, model);
        observing = true;
        sampleRequest(current -> {
            current.selectEnvironment(environment);
            current.selectModel(model);
            return current.begin(worldSeed, chunkX, chunkZ, config);
        }, accepted, failure);
    }

    public void step(List<Long> actionFrontiers, Runnable accepted,
                     Consumer<BackendException> failure) {
        sampleRequest(current -> current.step(actionFrontiers), accepted, failure);
    }

    public synchronized void stop() {
        sampleGeneration.incrementAndGet();
        if (!observing) return;
        observing = false;
        if (session != null) {
            request(current -> {
                current.stop();
                return null;
            }, ignored -> {}, error -> reportFailure("stop", error));
        }
    }

    public void selectModel(String model) {
        if (model.equals(OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL))) return;
        OptionTracker.setOption(OptionTracker.Option.EYE_BELIEF_MODEL, new JsonPrimitive(model));
        OptionTracker.writeOptions();
        if (session != null) {
            request(current -> {
                current.selectModel(model);
                return null;
            }, ignored -> configure(), error -> reportFailure("model selection", error));
        }
    }

    public void selectEnvironment(String environment) {
        if (environment.equals(OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT))) return;
        OptionTracker.setOption(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT, new JsonPrimitive(environment));
        OptionTracker.writeOptions();
        sessionGeneration.incrementAndGet();
        stop();
        notifyReady();
    }

    public synchronized void configure() {
        BackendCapabilities caps = capabilities;
        if (session == null || caps == null) return;
        JsonObject config = EyeInsideSettings.buildConfigPayload(caps,
                OptionTracker.getString(OptionTracker.Option.EYE_INSIDE_ENVIRONMENT),
                OptionTracker.getString(OptionTracker.Option.EYE_BELIEF_MODEL));
        long token = sampleGeneration.incrementAndGet();
        request(current -> current.configure(config), update -> publish(token, update, false), error -> {
            if (sampleGeneration.get() != token) return;
            reportFailure("configure", error);
            poll(token);
        });
    }

    public void preview(JsonObject params, Consumer<JsonObject> success,
                        Consumer<BackendException> failure) {
        request(current -> current.preview(params), success, failure);
    }

    public synchronized void reloadCores(Consumer<BackendCapabilities> success,
                                         Consumer<BackendException> failure) {
        long token = sampleGeneration.incrementAndGet();
        request(EyeInsideSession::reloadCores, updated -> {
            capabilities = updated;
            success.accept(updated);
            configure();
        }, error -> {
            failure.accept(error);
            poll(token);
        });
    }

    private static void reportFailure(String action, BackendException error) {
        LOGGER.warn("Eye Inside {} failed: {} {}", action, error.error, error.getMessage());
        sendChat("Could not " + action + " (" + error.getMessage() + ").", Formatting.RED);
    }

    public void refreshRooms() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getServer() != null) {
            ((MinecraftServerAccessor) client.getServer()).refreshRooms();
        }
    }

    private void closeBackend() {
        sampleGeneration.incrementAndGet();
        observing = false;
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
