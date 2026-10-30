package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

public final class BackendConnection implements AutoCloseable {
    private final Socket socket;
    private final BufferedReader reader;
    private final BufferedWriter writer;
    private final Gson gson = new Gson();
    private final AtomicReference<Pending> pending = new AtomicReference<>();
    private final Runnable onUnexpectedClose;
    private volatile boolean closed;

    public BackendConnection(Socket socket, Runnable onUnexpectedClose) throws IOException {
        this.socket = socket;
        this.reader = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                StandardCharsets.UTF_8));
        this.writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(),
                StandardCharsets.UTF_8));
        this.onUnexpectedClose = onUnexpectedClose;
        Thread readerThread = new Thread(this::readLoop, "eye-inside-reader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    public JsonObject request(String command, JsonObject params, long timeoutMs)
            throws BackendException {
        Pending request;
        synchronized (this) {
            if (closed) {
                throw new BackendException(BackendError.IO_ERROR, "connection closed");
            }
            request = new Pending(new CompletableFuture<>());
            if (!pending.compareAndSet(null, request)) {
                throw new BackendException(BackendError.IO_ERROR, "request already pending");
            }

            JsonObject message = new JsonObject();
            message.addProperty("cmd", command);
            message.add("params", params);
            try {
                writer.write(gson.toJson(message));
                writer.newLine();
                writer.flush();
            } catch (IOException e) {
                pending.compareAndSet(request, null);
                close();
                throw new BackendException(BackendError.IO_ERROR, e.getMessage(), e);
            }
        }

        try {
            JsonObject response = request.future.get(timeoutMs, TimeUnit.MILLISECONDS);
            JsonElement ok = response.get("ok");
            if (ok == null || !ok.isJsonPrimitive() || !ok.getAsJsonPrimitive().isBoolean()) {
                throw new BackendException(BackendError.IO_ERROR, "invalid response");
            }
            if (!ok.getAsBoolean()) {
                JsonObject error = response.getAsJsonObject("error");
                String code = error != null && error.has("code")
                        ? error.get("code").getAsString() : "error";
                String message = error != null && error.has("message")
                        ? error.get("message").getAsString() : "backend error";
                throw new BackendException(BackendError.REQUEST_FAILED, message, null, code);
            }

            JsonObject result = response.getAsJsonObject("result");
            if (result == null) {
                throw new BackendException(BackendError.IO_ERROR, "missing result");
            }
            return result;
        } catch (TimeoutException e) {
            close();
            throw new BackendException(BackendError.REQUEST_TIMEOUT, command + " timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BackendException(BackendError.IO_ERROR, "interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BackendException) {
                throw (BackendException) cause;
            }
            throw new BackendException(BackendError.IO_ERROR, cause.getMessage(), cause);
        } finally {
            pending.compareAndSet(request, null);
        }
    }

    private void readLoop() {
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                JsonObject response = new JsonParser().parse(line).getAsJsonObject();
                Pending request = pending.getAndSet(null);
                if (request == null) {
                    throw new IOException("response without pending request");
                }
                request.future.complete(response);
            }
        } catch (Exception e) {
            Pending request = pending.getAndSet(null);
            if (request != null) {
                request.future.completeExceptionally(new BackendException(
                        BackendError.IO_ERROR, e.getMessage(), e));
            }
        }

        boolean unexpected = !closed;
        close();
        if (unexpected && onUnexpectedClose != null) {
            onUnexpectedClose.run();
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        Pending request = pending.getAndSet(null);
        if (request != null) {
            request.future.completeExceptionally(new BackendException(
                    BackendError.IO_ERROR, "connection closed"));
        }
    }

    private static final class Pending {
        private final CompletableFuture<JsonObject> future;

        private Pending(CompletableFuture<JsonObject> future) {
            this.future = future;
        }
    }
}
