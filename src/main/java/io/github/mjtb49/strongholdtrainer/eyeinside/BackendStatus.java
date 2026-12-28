package io.github.mjtb49.strongholdtrainer.eyeinside;

import java.nio.file.Path;

public final class BackendStatus {
    public final BackendState state;
    public final BackendError error;
    public final String detail;
    public final Path logFile;
    public final int environmentCount;
    public final int retryAttempt;
    public final long retryAtMillis;
    public final String backendVersion;

    private BackendStatus(BackendState state, BackendError error, String detail, Path logFile,
                          int environmentCount, int retryAttempt, long retryAtMillis,
                          String backendVersion) {
        this.state = state;
        this.error = error;
        this.detail = detail == null ? "" : detail;
        this.logFile = logFile;
        this.environmentCount = environmentCount;
        this.retryAttempt = retryAttempt;
        this.retryAtMillis = retryAtMillis;
        this.backendVersion = backendVersion == null ? "" : backendVersion;
    }

    public static BackendStatus notStarted() {
        return new BackendStatus(BackendState.NOT_STARTED, null, "", null, 0, 0, 0L, "");
    }

    public static BackendStatus installing(String detail, Path logFile) {
        return new BackendStatus(BackendState.INSTALLING, null, detail, logFile, 0, 0, 0L, "");
    }

    public static BackendStatus installed(Path logFile) {
        return new BackendStatus(BackendState.INSTALLED, null, "", logFile, 0, 0, 0L, "");
    }

    public static BackendStatus starting() {
        return new BackendStatus(BackendState.STARTING, null, "", null, 0, 0, 0L, "");
    }

    public static BackendStatus ready(int environmentCount, String backendVersion, Path logFile) {
        return new BackendStatus(BackendState.READY, null, "", logFile, environmentCount, 0, 0L,
                backendVersion);
    }

    public static BackendStatus failed(BackendError error, String detail, Path logFile,
                                       int retryAttempt, long retryAtMillis) {
        return new BackendStatus(BackendState.FAILED, error, detail, logFile, 0, retryAttempt,
                retryAtMillis, "");
    }
}
