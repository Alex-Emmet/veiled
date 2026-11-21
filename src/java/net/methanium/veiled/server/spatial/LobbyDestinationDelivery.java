package net.methanium.veiled.server.spatial;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.spatial.NamedLocation;
import net.methanium.veiled.network.payload.spatial.LobbyDestinationsPayload;
import net.methanium.veiled.network.view.LobbyDestinationView;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.level.ServerPlayer;

public final class LobbyDestinationDelivery {
    private final PlayerSpatialContexts contexts;
    private final SpatialContextView context;
    private final List<LobbyDestinationView> destinations;
    private final Map<ServerPlayer, Long> sent = new IdentityHashMap<>();

    public LobbyDestinationDelivery(PlayerSpatialContexts contexts, SpatialContextView context, List<NamedLocation> locations) {
        this.contexts = contexts;
        this.context = context;
        destinations = locations.stream().map(location -> new LobbyDestinationView(location.id(), location.labelKey())).toList();
    }

    public void publish(ServerPlayer player) {
        if (destinations.isEmpty() || !ServerPlayNetworking.canSend(player, LobbyDestinationsPayload.TYPE)) return;
        long sequence = contexts.current(player).contextSequence();
        if (Long.valueOf(sequence).equals(sent.get(player)) || !contexts.canPublishDependents(player, context.id(), sequence)) return;
        try {
            ServerPlayNetworking.send(player, new LobbyDestinationsPayload(context.id().value(), sequence,
                context.mapId(), context.metadataRevision(), destinations));
            sent.put(player, sequence);
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Lobby destination delivery failed", failure);
        }
    }

    public void forget(ServerPlayer player) { sent.remove(player); }
}
