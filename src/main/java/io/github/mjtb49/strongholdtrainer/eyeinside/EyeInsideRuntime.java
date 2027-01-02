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

import java.io.IOException;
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

    private final Path gameDir = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
    private final Path root = gameDir.resolve(".eye_inside_next");
    private final Path installLog = root.resolve("logs/install.log");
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
        // Verify the bundled files on every client startup, including Native.
        startAttempt(false, false);
    }

    public void onPipelineChanged(Pipeline pipeline) {
        if (pipeline == Pipeline.EYE_INSIDE) {
            if (session != null) notifyReady();
            else restart(false);
        } else {
            cancelRetry();
            EyeInsidePathListener listener = pathListener;
            if (listener != null) listener.suspend();
            else stop();
        }
        refreshRooms();
    }

    public synchronized void restart(boolean repair) {
        if (starting.get() || shuttingDown) return;
        cancelRetry();
        startAttempt(false, repair);
    }

    private synchronized void startAttempt(boolean recovering, boolean repair) {
        if (shuttingDown || (recovering && retryAtMillis == 0)) {
            return;
        }
        if (!starting.compareAndSet(false, true)) {
            return;
        }
        if (!recovering) {
            retryAttempt = 0;
        }
        retryAtMillis = 0;
        status.set(recovering ? BackendStatus.starting() : BackendStatus.installing(
                repair ? "Repairing installation..." : "Checking installation...", installLog));
        long attemptGeneration = generation.incrementAndGet();
        scheduler.execute(() -> runStart(recovering, repair, attemptGeneration));
    }

    private void runStart(boolean recovering, boolean repair, long attemptGeneration) {
        EyeInsideBackend attempt = null;
        try {
            closeBackend();
            if (!recovering) {
                RuntimeInstaller.install(gameDir, repair,
                        message -> status.set(BackendStatus.installing(message, installLog)));
            }
            if (shuttingDown) return;
            EyeInsideConfig config = EyeInsideConfig.load(root);
            synchronized (this) {
                // Installation can finish while the player changes pipelines.
                if (Pipeline.current() == Pipeline.NATIVE) {
                    status.set(BackendStatus.installed(installLog));
                    starting.set(false);
                    return;
                }
            }
            status.set(BackendStatus.starting());
            attempt = new EyeInsideBackend(config, modVersion, () -> onBackendClosed(attemptGeneration));
            backend = attempt;
            BackendCapabilities newCapabilities = attempt.start();
            EyeInsideSession newSession = new EyeInsideSession(attempt);
            configureSelection(newCapabilities, newSession);
            capabilities = newCapabilities;
            sessionGeneration.incrementAndGet();
            session = newSession;
            status.set(BackendStatus.ready(newCapabilities.environmentCount,
                    attempt.getBackendVersion(), attempt.getLogFile()));
            retryAtMillis = 0;
            hadCrash = false;
            starting.set(false);
            LOGGER.info("Eye Inside backend ready: {}", attempt.getBackendVersion());
            if (recovering && Pipeline.current() == Pipeline.EYE_INSIDE) {
                sendChat("Backend restarted.", Formatting.GREEN);
            }
            MinecraftClient client = MinecraftClient.getInstance();
            if (client != null) client.execute(this::notifyReady);
            scheduler.schedule(() -> markStable(attemptGeneration),
                    STABLE_RESET_MS, TimeUnit.MILLISECONDS);
        } catch (IOException e) {
            LOGGER.error("Eye Inside Next installation failed", e);
            terminalFailure(BackendError.INSTALL_FAILED, e.getMessage(), installLog, false);
        } catch (BackendException e) {
            Path logFile = attempt == null ? installLog : attempt.getLogFile();
            closeBackend();
            LOGGER.warn("Eye Inside backend start failed: {} {}", e.error, e.getMessage());
            if (recovering ? isRetryableCrash(e.error)
                    : isRetryableStartupFailure(e.error)) {
                scheduleRestart(e.error, e.getMessage(), logFile);
            } else {
                terminalFailure(e.error, e.getMessage(), logFile, recovering);
            }
        } catch (Exception e) {
            Path logFile = attempt == null ? installLog : attempt.getLogFile();
            closeBackend();
            LOGGER.error("Eye Inside backend start crashed", e);
            terminalFailure(attempt == null ? BackendError.INSTALL_FAILED : BackendError.INTERNAL,
                    e.getMessage(), logFile, recovering);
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

    private void onBackendClosed(long attemptGeneration) {
        scheduler.execute(() -> {
            synchronized (this) {
                if (shuttingDown || backend == null || generation.get() != attemptGeneration
                        || !starting.compareAndSet(false, true)) return;
            }
            Path logFile = status.get().logFile;
            closeBackend();
            if (Pipeline.current() == Pipeline.NATIVE) {
                terminalFailure(BackendError.BACKEND_EXITED,
                        "backend connection closed", logFile, false);
                return;
            }
            scheduleRestart(BackendError.BACKEND_EXITED,
                    "backend connection closed", logFile);
        });
    }

    private synchronized void scheduleRestart(BackendError error, String detail, Path logFile) {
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
        retryFuture = scheduler.schedule(() -> startAttempt(true, false), delay, TimeUnit.MILLISECONDS);
        starting.set(false);
    }

    private void terminalFailure(BackendError error, String detail, Path logFile, boolean notify) {
        retryAtMillis = 0;
        status.set(BackendStatus.failed(error, detail, logFile, retryAttempt, 0));
        starting.set(false);
        LOGGER.warn("Eye Inside backend failed: {} {}", error, detail);
        if (!notify || !hadCrash) {
            if (Pipeline.current() == Pipeline.EYE_INSIDE) {
                sendChat("Backend unavailable. Open Eye Inside Next in Options to retry or repair.", Formatting.RED);
            }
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

    private synchronized void cancelRetry() {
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
                                            Consumer<EyeInsideSession.Update> accepted, Consumer<BackendException> failure) {
        long token = sampleGeneration.incrementAndGet();
        request(action, update -> {
            accepted.accept(update);
            publish(token, update, false);
        }, failure);
    }

    public boolean isCurrentSample(long token) {
        return observing && sampleGeneration.get() == token && !shuttingDown
                && session != null && Pipeline.current() == Pipeline.EYE_INSIDE;
    }

    private void publish(long token, EyeInsideSession.Update update, boolean polling) {
        if (!isCurrentSample(token)) return;
        EyeInsidePathListener listener = pathListener;
        if (listener != null) listener.onSample(token, update.digest, polling);
        if (update.digest != null && update.digest.runs == 0 && update.digest.error != null) {
            refreshCoreAvailability();
        }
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
                                   Consumer<EyeInsideSession.Update> accepted, Consumer<BackendException> failure) {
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

    public void events(List<EyeInsideSession.Event> events, Consumer<EyeInsideSession.Update> accepted,
                     Consumer<BackendException> failure) {
        sampleRequest(current -> current.events(events), accepted, failure);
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
        applyEnvironment();
    }

    public void applyEnvironment() {
        io.github.mjtb49.strongholdtrainer.map.SightTuner.environmentChanged();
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
        request(current -> current.preview(params), success, error -> {
            if ("not_available".equals(error.wireCode)) refreshCoreAvailability();
            failure.accept(error);
        });
    }

    // A native worker can fail after discovery. Ask for updated diagnostics
    // without reloading the cores or clearing the worker's failure state.
    private void refreshCoreAvailability() {
        request(EyeInsideSession::capabilities, updated -> capabilities = updated,
                error -> LOGGER.warn("Could not refresh core diagnostics", error));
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
            MinecraftClient client = MinecraftClient.getInstance();
            if (!shuttingDown && client != null) client.execute(this::refreshRooms);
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
        if (client == null) return;
        client.execute(() -> {
            if (client.player != null) {
                client.player.sendMessage(new LiteralText("[Eye Inside Next] ")
                        .formatted(Formatting.GOLD)
                        .append(new LiteralText(message).formatted(color)), false);
            }
        });
    }
}
