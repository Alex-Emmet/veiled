package net.methanium.veiled.acoustic;

public record AcousticCompilationProgress(AcousticCompilationJob.Phase phase, int scannedCells, int totalCells) {}
