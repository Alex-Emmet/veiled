package net.methanium.veiled.network.payload.spatial;

import net.methanium.veiled.map.model.MapIds;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.codec.cartography.MapElementCodec;
import net.methanium.veiled.network.view.LobbyDestinationView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyDestinationsPayload(UUID contextId, long contextSequence, String mapId, long metadataRevision,
        List<LobbyDestinationView> destinations) implements CustomPacketPayload {
    public static final Type<LobbyDestinationsPayload> TYPE = new Type<>(Veiled.id("lobby_destinations_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyDestinationsPayload> CODEC =
        StreamCodec.of(LobbyDestinationsPayload::write, LobbyDestinationsPayload::read);

    public LobbyDestinationsPayload {
        Objects.requireNonNull(contextId);
        MapIds.require(mapId);
        if (contextSequence < 0 || metadataRevision < 0)
            throw new IllegalArgumentException("Invalid lobby destination identity");
        destinations = List.copyOf(destinations);
        if (destinations.size() > SpatialMetadata.MAX_ENTRIES) throw new IllegalArgumentException("Too many lobby destinations");
        var ids = new HashSet<String>();
        for (var destination : destinations)
            if (!ids.add(destination.id())) throw new IllegalArgumentException("Duplicate lobby destination");
    }

    private static void write(RegistryFriendlyByteBuf buf, LobbyDestinationsPayload value) {
        buf.writeUUID(value.contextId());
        buf.writeVarLong(value.contextSequence());
        buf.writeUtf(value.mapId(), MapIds.MAX_LENGTH);
        buf.writeVarLong(value.metadataRevision());
        buf.writeVarInt(value.destinations().size());
        for (var row : value.destinations()) {
            buf.writeUtf(row.id(), SpatialMetadata.MAX_ID_LENGTH);
            buf.writeUtf(row.labelKey(), NamedLocation.MAX_LABEL_LENGTH);
        }
    }

    private static LobbyDestinationsPayload read(RegistryFriendlyByteBuf buf) {
        var id = buf.readUUID();
        long sequence = buf.readVarLong();
        var map = buf.readUtf(MapIds.MAX_LENGTH);
        long revision = buf.readVarLong();
        var rows = new ArrayList<LobbyDestinationView>();
        for (int count = MapElementCodec.count(buf, SpatialMetadata.MAX_ENTRIES); count > 0; count--)
            rows.add(new LobbyDestinationView(buf.readUtf(SpatialMetadata.MAX_ID_LENGTH), buf.readUtf(NamedLocation.MAX_LABEL_LENGTH)));
        return new LobbyDestinationsPayload(id, sequence, map, revision, rows);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
