package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

public final class EyeInsideBackend {
    private static final int PROTOCOL = 2;
    private static final int STARTUP_TIMEOUT_MS = 10000;
    private static final int ACCEPT_POLL_MS = 250;
    private static final int REQUEST_TIMEOUT_MS = 5000;

    private final EyeInsideConfig config;
    private final String modVersion;
    private final Runnable onUnexpectedClose;
    private final Path logFile;
    private final Path outLogFile;

    private volatile boolean closing;
    private volatile boolean ready;
    private ServerSocket listener;
    private Process process;
    private BackendConnection connection;
    private String backendVersion = "";

    public EyeInsideBackend(EyeInsideConfig config, String modVersion,
                            Runnable onUnexpectedClose) {
        this.config = config;
        this.modVersion = modVersion;
        this.onUnexpectedClose = onUnexpectedClose;
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
                .format(LocalDateTime.now());
        this.logFile = config.logsDirectory.resolve("backend-" + stamp + ".err.log");
        this.outLogFile = config.logsDirectory.resolve("backend-" + stamp + ".out.log");
    }

    public BackendCapabilities start() throws BackendException {
        try {
            listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            listener.setSoTimeout(ACCEPT_POLL_MS);

            ProcessBuilder builder = new ProcessBuilder(
                    config.pythonExecutable.toString(),
                    "-E", "-s", "-B",
                    "-u",
                    config.backendEntry.toString(),
                    "--port",
                    Integer.toString(listener.getLocalPort()));
            // A spawned worker must not inherit the launcher's Python installation.
            builder.environment().remove("PYTHONHOME");
            builder.environment().remove("PYTHONPATH");
            builder.directory(config.root.toFile());
            builder.redirectOutput(outLogFile.toFile());
            builder.redirectError(logFile.toFile());
            process = builder.start();

            Socket socket = accept();
            listener.close();
            listener = null;

            connection = new BackendConnection(socket, this::onConnectionClosed);

            JsonObject helloParams = new JsonObject();
            helloParams.addProperty("protocol", PROTOCOL);
            helloParams.addProperty("modVersion", modVersion);
            JsonObject helloResult;
            try {
                helloResult = connection.request("hello", helloParams, REQUEST_TIMEOUT_MS);
            } catch (BackendException e) {
                if ("unsupported_protocol".equals(e.wireCode)) {
                    throw new BackendException(BackendError.PROTOCOL_MISMATCH, e.getMessage(), e);
                }
                throw e;
            }
            if (helloResult.get("protocol").getAsInt() != PROTOCOL) {
                throw new BackendException(BackendError.PROTOCOL_MISMATCH,
                        "backend protocol " + helloResult.get("protocol").getAsInt());
            }
            backendVersion = helloResult.get("backendVersion").getAsString();

            JsonObject capabilitiesResult = connection.request("capabilities",
                    new JsonObject(), REQUEST_TIMEOUT_MS);
            BackendCapabilities capabilities = BackendCapabilities.parse(capabilitiesResult);
            ready = true;
            return capabilities;
        } catch (BackendException e) {
            close();
            throw e;
        } catch (IOException e) {
            close();
            throw new BackendException(BackendError.PROCESS_START_FAILED,
                    e.getMessage(), e);
        } catch (Exception e) {
            close();
            throw new BackendException(BackendError.INTERNAL, e.getMessage(), e);
        }
    }

    private Socket accept() throws BackendException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STARTUP_TIMEOUT_MS);
        while (true) {
            if (closing) {
                throw new BackendException(BackendError.IO_ERROR, "start cancelled");
            }
            if (!process.isAlive()) {
                throw new BackendException(BackendError.BACKEND_EXITED,
                        "exit code " + process.exitValue());
            }
            try {
                return listener.accept();
            } catch (SocketTimeoutException e) {
                if (System.nanoTime() > deadline) {
                    throw new BackendException(BackendError.STARTUP_TIMEOUT,
                            "no connection within " + STARTUP_TIMEOUT_MS + " ms");
                }
            } catch (IOException e) {
                throw new BackendException(BackendError.CONNECTION_FAILED,
                        e.getMessage(), e);
            }
        }
    }

    private synchronized void onConnectionClosed() {
        if (!ready || closing) {
            return;
        }
        ready = false;
        onUnexpectedClose.run();
    }

    public JsonObject request(String command, JsonObject params, long timeoutMs)
            throws BackendException {
        BackendConnection current = connection;
        if (!ready || current == null) {
            throw new BackendException(BackendError.IO_ERROR, "backend not ready");
        }
        try {
            return current.request(command, params, timeoutMs);
        } catch (BackendException e) {
            // Timeouts close the socket locally, bypassing the reader's EOF
            // callback. The next connection must replay the active path.
            if (e.error == BackendError.REQUEST_TIMEOUT || e.error == BackendError.IO_ERROR) {
                onConnectionClosed();
            }
            throw e;
        }
    }

    public Path getLogFile() {
        return logFile;
    }

    public String getBackendVersion() {
        return backendVersion;
    }

    public void close() {
        boolean wasReady = ready;
        closing = true;
        ready = false;

        if (connection != null) {
            if (wasReady) {
                try {
                    connection.request("shutdown", new JsonObject(), 1000);
                } catch (BackendException ignored) {
                }
            }
            connection.close();
            connection = null;
        }
        if (listener != null) {
            try {
                listener.close();
            } catch (IOException ignored) {
            }
            listener = null;
        }
        if (process != null) {
            try {
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroy();
                    if (!process.waitFor(1, TimeUnit.SECONDS)) {
                        process.destroyForcibly().waitFor(1, TimeUnit.SECONDS);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
            process = null;
        }
    }
}
