package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

record LanternSnapshotHeader(UUID matchId, UUID contextId, long contextSequence, Identifier dimension, long revision) {
    interface Stamped {
        UUID matchId();
        UUID contextId();
        long contextSequence();
        Identifier dimension();
        long revision();
    }

    static LanternSnapshotHeader of(Stamped payload) {
        return new LanternSnapshotHeader(payload.matchId(), payload.contextId(), payload.contextSequence(),
            payload.dimension(), payload.revision());
    }

    static final StreamCodec<RegistryFriendlyByteBuf, LanternSnapshotHeader> CODEC = StreamCodec.of(
        (buffer, header) -> {
            buffer.writeUUID(header.matchId());
            buffer.writeUUID(header.contextId());
            buffer.writeVarLong(header.contextSequence());
            buffer.writeIdentifier(header.dimension());
            buffer.writeVarLong(header.revision());
        }, buffer -> new LanternSnapshotHeader(buffer.readUUID(), buffer.readUUID(), buffer.readVarLong(),
            buffer.readIdentifier(), buffer.readVarLong()));
}
