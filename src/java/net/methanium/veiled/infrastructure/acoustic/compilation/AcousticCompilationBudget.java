package net.methanium.veiled.infrastructure.acoustic.compilation;

public record AcousticCompilationBudget(int maxScanCells, long scanNanosPerTick) {
    public AcousticCompilationBudget {
        if (maxScanCells <= 0 || scanNanosPerTick <= 0) throw new IllegalArgumentException("Acoustic work budgets must be positive");
    }
}
