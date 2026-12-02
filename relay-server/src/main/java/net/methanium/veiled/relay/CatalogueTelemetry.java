package net.methanium.veiled.relay;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.methanium.veiled.telemetry.TelemetryNumbers;
import net.methanium.veiled.telemetry.TelemetryObservation;

final class CatalogueTelemetry implements CatalogueObservations {
    private enum Result { SUCCESS, NOT_MODIFIED, INVALID, UNAVAILABLE, WRITE_FAILED, OVERLOADED }
    private final long[][][] counts = new long[Route.values().length][Result.values().length][3];
    private final BiConsumer<Route, Throwable> failureReporter;
    private long started = System.nanoTime();

    CatalogueTelemetry(BiConsumer<Route, Throwable> failureReporter) { this.failureReporter = failureReporter; }

    @Override public synchronized void rejected(Route route) { add(route, Result.OVERLOADED, 0, 0); }

    @Override public synchronized void completed(Route route, int status, long durationNanos, long bytesWritten, boolean delivered) {
        Result result = !delivered ? Result.WRITE_FAILED : status == 304 ? Result.NOT_MODIFIED : status < 400
            ? Result.SUCCESS : status < 500 ? Result.INVALID : Result.UNAVAILABLE;
        add(route, result, durationNanos, bytesWritten);
    }

    private void add(Route route, Result result, long durationNanos, long bytesWritten) {
        long[] values = counts[route.ordinal()][result.ordinal()];
        values[0]++;
        values[1] += durationNanos;
        values[2] += bytesWritten;
    }

    @Override public void failed(Route route, Throwable failure) {
        try { failureReporter.accept(route, failure); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    synchronized List<TelemetryObservation> drain() {
        long now = System.nanoTime();
        var observations = new ArrayList<TelemetryObservation>();
        for (var route : Route.values()) for (var result : Result.values()) {
            var values = counts[route.ordinal()][result.ordinal()];
            if (values[0] == 0) continue;
            observations.add(TelemetryObservation.info("relay.catalogue.window", Map.of("route", route.name(), "catalogue_result", result.name()),
                new TelemetryNumbers(Map.of("count", values[0], "sum_nanos", values[1], "written_bytes", values[2],
                    "window_duration_nanos", now - started), Map.of())));
            java.util.Arrays.fill(values, 0);
        }
        started = now;
        return List.copyOf(observations);
    }
}
