package net.methanium.veiled.server.spatial;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.spatial.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LiveCartographyDelivery {
    private static final class Delivery {
        final ServerPlayer player;
        final long sequence;
        int next = -1;
        long retryAfter;
        Delivery(ServerPlayer player, long sequence) { this.player = player; this.sequence = sequence; }
    }
    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final SpatialContextView context;
    private final byte[] bytes;
    private final String hash;
    private final int fragments;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    public LiveCartographyDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, CartographyDefinition book) {
        this.server = server; this.contexts = contexts; this.context = context;
        bytes = book == null ? null : CartographyCodec.encode(book);
        hash = bytes == null ? "" : CartographyCodec.hash(bytes);
        fragments = bytes == null ? 0 : (bytes.length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES;
    }
    public void tick(Collection<ServerPlayer> recipients) {
        var online = new HashSet<UUID>();
        for (var player : recipients) {
            if (!player.level().dimension().identifier().toString().equals(context.dimension())) continue;
            long sequence = contexts.attach(player, context).contextSequence();
            online.add(player.getUUID());
            if (bytes == null) continue;
            var previous = deliveries.get(player.getUUID());
            if (previous == null || previous.player != player || previous.sequence != sequence) {
                deliveries.put(player.getUUID(), new Delivery(player, sequence));
                ServerPlayNetworking.send(player, new LiveCartographyManifestPayload(context.id().value(), sequence, context.dimension(),
                    context.mapId(), context.metadataRevision(), hash, bytes.length, fragments));
            }
        }
        deliveries.keySet().retainAll(online);
        if (bytes == null) return;
        var scheduler = net.methanium.veiled.server.ServerRuntime.get(server).assetSendScheduler();
        for (var delivery : deliveries.values()) {
            if (delivery.next < 0 || delivery.next >= fragments) continue;
            scheduler.offer(delivery, delivery.player, () -> Math.min(CartographyLimits.FRAGMENT_BYTES,
                    bytes.length - delivery.next * CartographyLimits.FRAGMENT_BYTES) + 512, () -> {
                if (deliveries.get(delivery.player.getUUID()) != delivery || !contexts.matches(delivery.player, context.id(), delivery.sequence)) return false;
                int offset = delivery.next * CartographyLimits.FRAGMENT_BYTES;
                ServerPlayNetworking.send(delivery.player, new LiveCartographyFragmentPayload(context.id().value(), delivery.sequence, hash,
                    delivery.next, Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + CartographyLimits.FRAGMENT_BYTES))));
                return ++delivery.next < fragments;
            });
        }
    }
    public void request(ServerPlayer player, UUID id, long sequence, String requestedHash) {
        var delivery = deliveries.get(player.getUUID());
        if (bytes == null || delivery == null || delivery.player != player || !id.equals(context.id().value())
                || !contexts.matches(player, context.id(), sequence) || delivery.sequence != sequence || !hash.equals(requestedHash)
                || server.getTickCount() < delivery.retryAfter || delivery.next >= 0 && delivery.next < fragments) return;
        delivery.next = 0; delivery.retryAfter = server.getTickCount() + 100L;
    }
    public void forget(UUID id) { deliveries.remove(id); }
}
