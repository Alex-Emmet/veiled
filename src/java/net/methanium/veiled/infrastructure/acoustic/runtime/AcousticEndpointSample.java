package net.methanium.veiled.infrastructure.acoustic.runtime;

public record AcousticEndpointSample(long ordinal, long capturedAtNanos, long maxAgeNanos) {
    public boolean freshAt(long nowNanos) {
        long age = nowNanos - capturedAtNanos;
        return age >= 0 && age < maxAgeNanos;
    }
}
