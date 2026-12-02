package net.methanium.veiled.client.panorama;

/** Motion is advanced by application frames, never by GUI extraction. */
public final class PanoramaMotion {
    private final double degreesPerSecond;
    private final long maximumStepNanos;
    private long lastFrame = -1, lastNanos;
    private boolean visibleLastFrame;
    private double angle;
    public PanoramaMotion(double degreesPerSecond, long maximumStepNanos) {
        if (!Double.isFinite(degreesPerSecond) || degreesPerSecond < 0 || maximumStepNanos <= 0)
            throw new IllegalArgumentException("Invalid motion policy");
        this.degreesPerSecond = degreesPerSecond;
        this.maximumStepNanos = maximumStepNanos;
    }
    public void reset(float initialYaw) {
        if (!Float.isFinite(initialYaw)) throw new IllegalArgumentException("Invalid heading");
        angle = initialYaw;
        lastFrame = -1;
        visibleLastFrame = false;
    }
    public void advance(PanoramaFrameClock.Stamp frame, double speedPreference, boolean visible) {
        if (frame.frameId() <= lastFrame) return;
        if (!Double.isFinite(speedPreference) || speedPreference < 0) throw new IllegalArgumentException("Invalid speed");
        boolean consecutive = lastFrame >= 0 && frame.frameId() == lastFrame + 1;
        long elapsed = consecutive ? Math.max(0, frame.nanos() - lastNanos) : 0;
        boolean advance = visible && visibleLastFrame && consecutive;
        lastFrame = frame.frameId();
        lastNanos = frame.nanos();
        visibleLastFrame = visible;
        if (advance) angle = (angle + Math.min(elapsed, maximumStepNanos) / 1_000_000_000.0
            * degreesPerSecond * speedPreference) % 360.0;
    }
    public float yaw() { return (float) angle; }
}
