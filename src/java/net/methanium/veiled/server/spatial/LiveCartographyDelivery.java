package net.methanium.veiled.server.spatial;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LiveCartographyDelivery {
    private final MinecraftServer server;
    private final SpatialContextView context;
    private final byte[] bytes;
    private final String hash;
    private final int fragments;
    private final SpatialTransfers<SpatialTransfers.Recipient> deliveries;
    public LiveCartographyDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, CartographyDefinition book) {
        this.server = server; this.context = context;
        deliveries = new SpatialTransfers<>(server, contexts, context, SpatialTransfers.Recipient::new);
        bytes = book == null ? null : CartographyCodec.encode(book);
        hash = bytes == null ? "" : CartographyCodec.hash(bytes);
        fragments = bytes == null ? 0 : (bytes.length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES;
    }
    public void tick(Collection<ServerPlayer> recipients) {
        deliveries.update(recipients, bytes != null, this::publishManifest);
        if (bytes == null) return;
        var scheduler = ServerRuntime.get(server).assetSendScheduler();
        for (var delivery : deliveries.active()) {
            if (delivery.next < 0 || delivery.next >= fragments) continue;
            scheduler.offer(delivery, delivery.player, () -> Math.min(CartographyLimits.FRAGMENT_BYTES,
                    bytes.length - delivery.next * CartographyLimits.FRAGMENT_BYTES) + 512, () -> {
                if (!deliveries.canPublish(delivery)) return false;
                int offset = delivery.next * CartographyLimits.FRAGMENT_BYTES;
                ServerPlayNetworking.send(delivery.player, new LiveCartographyFragmentPayload(context.id().value(), delivery.sequence, hash,
                    delivery.next, Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + CartographyLimits.FRAGMENT_BYTES))));
                return ++delivery.next < fragments;
            });
        }
    }
    private void publishManifest(SpatialTransfers.Recipient delivery) {
        if (delivery.manifestSent || !deliveries.canPublish(delivery)) return;
        try {
            ServerPlayNetworking.send(delivery.player, new LiveCartographyManifestPayload(context.id().value(), delivery.sequence,
                context.dimension(), context.mapId(), context.metadataRevision(), hash, bytes.length, fragments));
            delivery.manifestSent = true;
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Live cartography manifest delivery failed", failure);
        }
    }

    public void request(ServerPlayer player, UUID id, long sequence, String requestedHash) {
        if (bytes != null && hash.equals(requestedHash)) deliveries.request(player, id, sequence, fragments);
    }
    public void forget(UUID id) { deliveries.forget(id); }
    public void forget(ServerPlayer player) { deliveries.forget(player); }
}
