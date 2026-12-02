package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapManifestPayload(RecapKey key, long revision, java.util.UUID requestId, String hash, int fragmentCount,
        int totalBytes) implements CustomPacketPayload {
    public static final Type<RecapManifestPayload> TYPE = new Type<>(Veiled.id("recap_manifest_v2"));
    public RecapManifestPayload {
        Objects.requireNonNull(key); Objects.requireNonNull(requestId); RecapProtocol.revision(revision); RecapProtocol.hash(hash);
        RecapProtocol.LIMITS.validateManifest(fragmentCount, totalBytes);
    }
    public static final StreamCodec<RegistryFriendlyByteBuf, RecapManifestPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.key.roomEpoch()); buf.writeUUID(value.key.matchId()); buf.writeVarLong(value.revision);
        buf.writeUUID(value.requestId);
        buf.writeUtf(value.hash, 64); buf.writeVarInt(value.fragmentCount); buf.writeVarInt(value.totalBytes);
    }, buf -> new RecapManifestPayload(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarLong(), buf.readUUID(),
        buf.readUtf(64), buf.readVarInt(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
