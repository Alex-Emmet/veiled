package net.methanium.veiled.debug.performance;

import net.methanium.veiled.debug.performance.NavigationCompilationStats;

/** One compilation, later annotated by artifact I/O and the publication owner. */
public record PublicationReport(String mapId, long revision, long captureWallNanos, long workerQueueNanos,
        long acousticCompilationNanos, long navigationCompilationNanos, long capturedSections, long reusedSections,
        NavigationCompilationStats navigation, long navigationArtifactBytes, String optionalNavigationFailure,
        long publicationWallNanos, boolean committed) {
    public PublicationReport withArtifactBytes(long bytes) {
        return new PublicationReport(mapId, revision, captureWallNanos, workerQueueNanos, acousticCompilationNanos,
            navigationCompilationNanos, capturedSections, reusedSections, navigation, bytes, optionalNavigationFailure,
            publicationWallNanos, committed);
    }
    public PublicationReport committed(long nanos) {
        return new PublicationReport(mapId, revision, captureWallNanos, workerQueueNanos, acousticCompilationNanos,
            navigationCompilationNanos, capturedSections, reusedSections, navigation, navigationArtifactBytes,
            optionalNavigationFailure, nanos, true);
    }
}
