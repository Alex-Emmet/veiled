package net.methanium.veiled.acoustic;

public record AcousticCompilationBudget(int scanCells, int roomCells) {
    public AcousticCompilationBudget {
        if (scanCells <= 0 || roomCells <= 0) throw new IllegalArgumentException("Acoustic work budgets must be positive");
    }
}
