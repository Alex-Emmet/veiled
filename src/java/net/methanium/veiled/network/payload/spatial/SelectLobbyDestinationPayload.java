package net.methanium.veiled.network.payload.spatial;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectLobbyDestinationPayload(UUID contextId, long contextSequence, long metadataRevision,
        String locationId) implements CustomPacketPayload {
    public static final Type<SelectLobbyDestinationPayload> TYPE = new Type<>(Veiled.id("select_lobby_destination_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SelectLobbyDestinationPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.contextId());
            buf.writeVarLong(value.contextSequence());
            buf.writeVarLong(value.metadataRevision());
            buf.writeUtf(value.locationId(), SpatialMetadata.MAX_ID_LENGTH);
        },
        buf -> new SelectLobbyDestinationPayload(buf.readUUID(), buf.readVarLong(), buf.readVarLong(),
            buf.readUtf(SpatialMetadata.MAX_ID_LENGTH)));

    public SelectLobbyDestinationPayload {
        Objects.requireNonNull(contextId);
        if (contextSequence < 0 || metadataRevision < 0) throw new IllegalArgumentException("Invalid lobby revision");
        SpatialMetadata.requireId(locationId);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
