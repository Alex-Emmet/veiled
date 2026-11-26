package net.methanium.veiled.server.runtime;

public final class ServerNextTickQueueFixture {
    private ServerNextTickQueueFixture() {}

    public static ServerNextTickQueue withFixedClock() {
        return new ServerNextTickQueue(() -> 0L);
    }
}
