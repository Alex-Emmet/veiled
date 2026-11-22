package net.methanium.veiled.infrastructure.world.preparation;

import java.util.Set;

import net.minecraft.server.level.ServerLevel;

public final class PreparedChunkLease {
    private final ServerLevel level;
    private final Set<Long> chunks;
    private final int radius;
    private final java.util.function.LongConsumer releaseTicket;
    private boolean released;
    private int releasedChunks;

    PreparedChunkLease(ServerLevel level, Set<Long> chunks, int radius, java.util.function.LongConsumer releaseTicket) {
        this.level = level;
        // The preparation queue appends issued tickets on the server thread until completion or release.
        this.chunks = chunks;
        this.radius = radius;
        this.releaseTicket = releaseTicket;
    }

    public int chunkCount() { return chunks.size() + releasedChunks; }
    public int radius() { return radius; }

    public boolean released() { return released; }

    public void release() {
        if (released) return;
        retainOnly(Set.of());
        released = true;
    }

    void retainOnly(Set<Long> retained) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Chunk preparation lease must be released on the server thread");
        }

        var owned = chunks.iterator();
        while (owned.hasNext()) {
            long chunk = owned.next();
            if (retained.contains(chunk)) continue;

            releaseTicket.accept(chunk);
            owned.remove();
            releasedChunks++;
        }
    }
}
