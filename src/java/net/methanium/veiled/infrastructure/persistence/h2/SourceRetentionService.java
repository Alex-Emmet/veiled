package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class SourceRetentionService {
    public enum Phase { PUBLICATIONS, REVISIONS, VALUES, BLOBS }
    public record Cursor(Phase phase, UUID map, long ordinal, long order, UUID publication, String digest, int table) {
        public static final Cursor START = new Cursor(Phase.PUBLICATIONS, null, -1, -1, null, null, 0);
    }
    public record Observation(Phase phase, String identity, boolean historicalCandidate, Set<String> blockedReasons) {
        public Observation { blockedReasons = Set.copyOf(blockedReasons); }
    }
    public record Report(Cursor next, List<Observation> observations, boolean sweepCompleted, boolean deferred,
            long elapsedNanos, String detail) {
        public Report { observations = List.copyOf(observations); }
    }

    private final SourceRetentionRepository repository;
    private Cursor cursor = Cursor.START;
    private boolean accepting = true;

    SourceRetentionService(H2SourceDatabase database) { repository = new SourceRetentionRepository(database); }

    public synchronized Report observe() {
        if (!accepting) return new Report(cursor, List.of(), false, true, 0, "Retention observation is stopped");
        long started = System.nanoTime();
        try {
            var report = repository.observe(cursor, 32, Duration.ofSeconds(1));
            cursor = report.next();
            return report;
        } catch (SQLException contention) {
            return new Report(cursor, List.of(), false, true, System.nanoTime() - started,
                "Database observation deferred: " + contention.getMessage());
        }
    }

    synchronized void stopAdmission() { accepting = false; }
}
