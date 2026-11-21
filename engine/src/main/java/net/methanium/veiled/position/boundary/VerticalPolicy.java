package net.methanium.veiled.position.boundary;

public sealed interface VerticalPolicy permits VerticalPolicy.Unbounded,
        VerticalPolicy.RecoveryBand, VerticalPolicy.SolidBand {
    record Unbounded() implements VerticalPolicy {}

    // Foot position only. Leaving the band requests exceptional recovery.
    record RecoveryBand(double minFeetY, double maxFeetY) implements VerticalPolicy {
        public RecoveryBand { requireInterval(minFeetY, maxFeetY); }
    }

    // Full body. These planes supply real support/ceiling collision.
    record SolidBand(double minBodyY, double maxBodyY) implements VerticalPolicy {
        public SolidBand { requireInterval(minBodyY, maxBodyY); }
    }

    private static void requireInterval(double min, double max) {
        if (!Double.isFinite(min) || !Double.isFinite(max) || min >= max)
            throw new IllegalArgumentException("Invalid vertical boundary interval");
    }
}
