package net.methanium.veiled.client.diagnostics;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.UUID;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.RecordingState;

/** Explicit local profiling only. JFR content never enters the remote report transport. */
final class LocalDiagnosticProfile implements AutoCloseable {
    private static final Duration MAX_DURATION = Duration.ofMinutes(2);
    private static final long MAX_BYTES = 16L * 1024 * 1024;
    private Recording recording;

    void start() throws IOException, java.text.ParseException {
        if (recording != null) throw new IllegalStateException("Save or discard the current recording first");
        Recording next = new Recording(Configuration.getConfiguration("profile"));
        try {
            next.setName("Veiled local client investigation");
            next.setMaxSize(MAX_BYTES);
            next.setMaxAge(MAX_DURATION);
            next.setDuration(MAX_DURATION);
            next.start();
            recording = next;
        } catch (RuntimeException failure) {
            next.close();
            throw failure;
        }
    }

    Path stopAndSave(Path directory) throws IOException {
        if (recording == null) throw new IllegalStateException("No local recording exists");
        Recording completed = recording;
        recording = null;
        try (completed) {
            if (completed.getState() == RecordingState.RUNNING) completed.stop();
            Files.createDirectories(directory);
            Path path = directory.resolve("profile-" + UUID.randomUUID() + ".jfr");
            completed.dump(path);
            return path;
        }
    }

    @Override public void close() {
        if (recording != null) recording.close();
        recording = null;
    }
}
