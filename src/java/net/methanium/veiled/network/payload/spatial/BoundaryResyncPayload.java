package net.methanium.veiled.network.payload.spatial;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Carries no player, geometry or permission; the server answers from its own state for the sender.
public record BoundaryResyncPayload(UUID contextId, long contextSequence) implements CustomPacketPayload {
    public BoundaryResyncPayload {
        Objects.requireNonNull(contextId);
        if (contextSequence < 0) throw new IllegalArgumentException("Negative sequence");
    }
    public static final Type<BoundaryResyncPayload> TYPE = new Type<>(net.methanium.veiled.Veiled.id("spatial_boundaries_resync_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BoundaryResyncPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.contextId());
            buf.writeVarLong(payload.contextSequence());
        },
        buf -> new BoundaryResyncPayload(buf.readUUID(), buf.readVarLong()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
