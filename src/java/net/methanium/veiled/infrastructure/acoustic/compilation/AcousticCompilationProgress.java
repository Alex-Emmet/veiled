package net.methanium.veiled.infrastructure.acoustic.compilation;

public record AcousticCompilationProgress(AcousticCompilationJob.Phase phase, int scannedCells, int totalCells,
        long processedSections, long copiedSections, long reusedSections, long totalSections) {
    public AcousticCompilationProgress(AcousticCompilationJob.Phase phase, int scannedCells, int totalCells) {
        this(phase, scannedCells, totalCells, 0, 0, 0, 0);
    }
}
