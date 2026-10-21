package net.methanium.veiled.debug.performance;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class PerformanceReportWriter {
    private PerformanceReportWriter() {}
    public static List<String> summary(PerformanceSnapshot snapshot, String prefix) {
        var lines = new ArrayList<String>();
        for (var stage : PerformanceStage.values()) {
            var metric = snapshot.execution().get(stage);
            if (!stage.name().startsWith(prefix) || metric.count() == 0
                    && snapshot.queueWait().get(stage).count() == 0 && snapshot.wall().get(stage).count() == 0) continue;
            lines.add(String.format(Locale.ROOT, "%s count=%d total=%.2fms mean=%.3fms max=%.3fms p50<=%.3fms p95<=%.3fms queue=%.2fms wall=%.2fms",
                stage, metric.count(), metric.totalNanos() / 1e6, metric.totalNanos() / 1e6 / Math.max(1, metric.count()),
                metric.maximumNanos() / 1e6, metric.percentile(.5) / 1e6, metric.percentile(.95) / 1e6,
                snapshot.queueWait().get(stage).totalNanos() / 1e6, snapshot.wall().get(stage).totalNanos() / 1e6));
        }
        snapshot.counters().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
            .filter(entry -> entry.getKey().name().startsWith(prefix) && entry.getValue() != 0)
            .forEach(entry -> lines.add(entry.getKey() + "=" + entry.getValue()));
        snapshot.gauges().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
            .filter(entry -> entry.getKey().name().startsWith(prefix)).forEach(entry -> lines.add(entry.getKey() + "=" + entry.getValue()));
        if (lines.isEmpty()) lines.add("No observations recorded.");
        return List.copyOf(lines);
    }
    public static Path write(Path directory, PerformanceSnapshot snapshot) throws IOException {
        Files.createDirectories(directory);
        Path target = directory.resolve("performance-" + java.time.Instant.now().toEpochMilli() + "-" + java.util.UUID.randomUUID() + ".json");
        var json = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
        record StageReport(PerformanceStage stage, long wallDurationNanos, long executionDurationNanos,
            long queueWaitNanos, PerformanceSnapshot.Metric execution, PerformanceSnapshot.Metric queueWait,
            PerformanceSnapshot.Metric wall) {}
        var stages = java.util.Arrays.stream(PerformanceStage.values()).map(stage -> new StageReport(stage,
            snapshot.wall().get(stage).totalNanos(), snapshot.execution().get(stage).totalNanos(),
            snapshot.queueWait().get(stage).totalNanos(), snapshot.execution().get(stage),
            snapshot.queueWait().get(stage), snapshot.wall().get(stage))).toList();
        var report = java.util.Map.of("formatVersion", 1, "createdAt", java.time.Instant.now().toString(),
            "stages", stages, "startups", snapshot.startups(), "counters", snapshot.counters(),
            "publications", snapshot.publications(), "gauges", snapshot.gauges());
        try (var writer = Files.newBufferedWriter(target)) { json.toJson(report, writer); }
        return target;
    }
}
