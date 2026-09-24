package net.methanium.veiled.network.view;

public record TableLayoutView(int seatCount, int executionSlotCount) {
    public TableLayoutView {
        if (seatCount < 0) throw new IllegalArgumentException("Seat count cannot be negative");
        if (executionSlotCount < 0) throw new IllegalArgumentException("Execution slot count cannot be negative");
    }
}
