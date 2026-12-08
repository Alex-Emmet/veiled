package net.methanium.veiled.network.payload.setup.snapshot;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetupSnapshotFailurePayload(UUID requestId, String errorKey) implements CustomPacketPayload {
    public static final Type<SetupSnapshotFailurePayload> TYPE = new Type<>(Veiled.id("setup_snapshot_failure"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetupSnapshotFailurePayload> CODEC = StreamCodec.of(
        (buf, payload) -> { buf.writeUUID(payload.requestId()); buf.writeUtf(payload.errorKey()); },
        buf -> new SetupSnapshotFailurePayload(buf.readUUID(), buf.readUtf()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
