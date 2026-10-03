package net.methanium.veiled.world;

import java.util.Set;

import net.minecraft.server.level.ServerLevel;

public final class PreparedChunkLease {
    private final ServerLevel level;
    private final Set<Long> ticketCenters;
    private final int radius;
    private final java.util.function.LongConsumer releaseTicket;
    private boolean released;

    PreparedChunkLease(ServerLevel level, Set<Long> ticketCenters, int radius, java.util.function.LongConsumer releaseTicket) {
        this.level = level;
        this.ticketCenters = Set.copyOf(ticketCenters);
        this.radius = radius;
        this.releaseTicket = releaseTicket;
    }

    public int ticketCenterCount() { return ticketCenters.size(); }
    public int radius() { return radius; }

    public boolean released() { return released; }

    public void release() {
        if (released) return;
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Chunk preparation lease must be released on the server thread");
        }
        for (long packed : ticketCenters) {
            releaseTicket.accept(packed);
        }
        released = true;
    }
}
