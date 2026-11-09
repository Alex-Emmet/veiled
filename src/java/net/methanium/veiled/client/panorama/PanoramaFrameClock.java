package net.methanium.veiled.client.panorama;

public final class PanoramaFrameClock {
    public record Stamp(long frameId, long nanos) {}
    private static long nextId;
    private static Stamp current = new Stamp(0, 0);
    private PanoramaFrameClock() {}
    public static Stamp begin(long nanos) { return current = new Stamp(++nextId, nanos); }
    public static Stamp current() { return current; }
}
