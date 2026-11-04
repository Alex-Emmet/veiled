package net.methanium.veiled.server.match;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.map.cartography.CartographyLimits;
import net.methanium.veiled.network.CartographyCodec;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.minecraft.server.level.ServerPlayer;

public final class MatchCartography {
    private static final class Delivery {
        final ServerPlayer player;
        int next = -1;
        long retryAfter;
        Delivery(ServerPlayer player) { this.player = player; }
    }
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final byte[] bytes;
    private final String hash;
    private final int fragments;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private int rotation;

    public MatchCartography(MinecraftMatchHost host, GameSession session) {
        this.host = host; this.session = session;
        byte[] encoded = null;
        if (session.map().cartography() != null) {
            try { encoded = CartographyCodec.encode(session.map().cartography()); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Match cartography unavailable", failure); }
        }
        bytes = encoded;
        hash = bytes == null ? "" : CartographyCodec.hash(bytes);
        fragments = bytes == null ? 0 : (bytes.length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES;
    }

    public void tick() {
        var online = new HashSet<UUID>();
        for (var participant : session.players()) {
            var player = host.player(participant.id());
            if (player == null || player.level() != host.runtimeLevel()) continue;
            online.add(participant.id());
            var previous = deliveries.get(participant.id());
            if (previous == null || previous.player != player) {
                deliveries.put(participant.id(), new Delivery(player));
                if (bytes == null) ServerPlayNetworking.send(player, new CartographyUnavailablePayload(session.matchId().value()));
                else ServerPlayNetworking.send(player, new CartographyManifestPayload(session.matchId().value(), host.runtimeWorldId(),
                    session.map().id(), session.map().revision(), hash, bytes.length, fragments));
            }
        }
        deliveries.keySet().retainAll(online);
        var active = List.copyOf(deliveries.values());
        if (active.isEmpty() || bytes == null) return;
        int budget = 16, first = Math.floorMod(rotation++, active.size());
        for (int round = 0; round < 4 && budget > 0; round++) for (int i = 0; i < active.size() && budget > 0; i++) {
            var delivery = active.get((first + i) % active.size());
            if (delivery.next < 0 || delivery.next >= fragments) continue;
            int offset = delivery.next * CartographyLimits.FRAGMENT_BYTES;
            ServerPlayNetworking.send(delivery.player, new CartographyFragmentPayload(session.matchId().value(), hash,
                delivery.next++, Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + CartographyLimits.FRAGMENT_BYTES))));
            budget--;
        }
    }

    public void request(UUID player, UUID match, String requestedHash) {
        var delivery = deliveries.get(player);
        if (bytes == null || delivery == null || !session.matchId().value().equals(match) || !hash.equals(requestedHash)
                || session.currentTick() < delivery.retryAfter || delivery.next >= 0 && delivery.next < fragments) return;
        delivery.next = 0; delivery.retryAfter = session.currentTick() + 100;
    }
    public void forget(UUID player) { deliveries.remove(player); }
}
