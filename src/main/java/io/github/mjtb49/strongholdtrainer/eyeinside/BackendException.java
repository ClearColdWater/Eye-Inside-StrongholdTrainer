package io.github.mjtb49.strongholdtrainer.eyeinside;

public class BackendException extends Exception {
    public final BackendError error;
    public final String wireCode;

    public BackendException(BackendError error, String detail) {
        this(error, detail, null, null);
    }

    public BackendException(BackendError error, String detail, Throwable cause) {
        this(error, detail, cause, null);
    }

    public BackendException(BackendError error, String detail, Throwable cause, String wireCode) {
        super(detail == null ? error.name() : detail, cause);
        this.error = error;
        this.wireCode = wireCode;
    }
}
