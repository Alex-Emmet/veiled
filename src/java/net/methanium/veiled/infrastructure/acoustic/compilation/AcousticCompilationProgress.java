package net.methanium.veiled.infrastructure.acoustic.compilation;

public record AcousticCompilationProgress(AcousticCompilationJob.Phase phase, int scannedCells, int totalCells,
        long processedSections, long copiedSections, long reusedSections, long totalSections, CaptureWait waiting) {
    public enum CaptureWait { NONE, TICK_HEADROOM, CAPTURE_WRITER, CAPTURE_CREDITS, CHUNK_LOAD }

    public AcousticCompilationProgress(AcousticCompilationJob.Phase phase, int scannedCells, int totalCells) {
        this(phase, scannedCells, totalCells, 0, 0, 0, 0, CaptureWait.NONE);
    }
}
