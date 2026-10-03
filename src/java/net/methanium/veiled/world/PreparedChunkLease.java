package net.methanium.veiled.world;

import java.util.Set;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

public final class PreparedChunkLease {
    private final ServerLevel level;
    private final Set<Long> ticketCenters;
    private final int radius;
    private boolean released;

    PreparedChunkLease(ServerLevel level, Set<Long> ticketCenters, int radius) {
        this.level = level;
        this.ticketCenters = Set.copyOf(ticketCenters);
        this.radius = radius;
    }

    public int ticketCenterCount() { return ticketCenters.size(); }

    public boolean released() { return released; }

    public void release() {
        if (released) return;
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Chunk preparation lease must be released on the server thread");
        }
        for (long packed : ticketCenters) {
            level.getChunkSource().removeTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(ChunkPos.getX(packed), ChunkPos.getZ(packed)), radius);
        }
        released = true;
    }
}
