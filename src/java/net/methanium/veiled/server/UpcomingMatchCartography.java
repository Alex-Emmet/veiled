package net.methanium.veiled.server;

import static net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.PREVIEW;
import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.MapDefinition;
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

/** Only published, authored cartography is shared with waiting players. */
final class UpcomingMatchCartography {
    private final GameManager manager;
    private MapDefinition selected;
    private byte[] bytes;
    private String hash = "";
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private static final class Delivery {
        final ServerPlayer player;
        int next = -1;
        long retryAt;
        Delivery(ServerPlayer player) { this.player = player; }
    }

    UpcomingMatchCartography(GameManager manager) { this.manager = manager; }

    void tick() {
        var map = manager.waitingConfig().mapId() == null ? null : manager.matchMap(manager.waitingConfig().mapId());
        if (selected != map) {
            selected = map; bytes = null; hash = ""; deliveries.clear();
            if (map != null && map.cartography() != null) {
                try { bytes = CartographyCodec.encode(map.cartography()); hash = CartographyCodec.hash(bytes); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Lobby cartography unavailable", failure); }
            }
        }
        var online = new HashSet<UUID>();
        for (var player : manager.server.getPlayerList().getPlayers()) {
            if (manager.mapAdmin().hasActiveSession(player.getUUID())) continue;
            if (manager.isActiveMatchLevel(player.level())) continue;
            online.add(player.getUUID());
            var delivery = deliveries.get(player.getUUID());
            if (delivery == null || delivery.player != player) {
                delivery = new Delivery(player); deliveries.put(player.getUUID(), delivery);
                if (bytes == null) ServerPlayNetworking.send(player, new CartographyUnavailablePayload(PREVIEW));
                else ServerPlayNetworking.send(player, new CartographyManifestPayload(PREVIEW, "", map.id(), map.revision(), hash,
                    bytes.length, (bytes.length + CartographyLimits.FRAGMENT_BYTES - 1) / CartographyLimits.FRAGMENT_BYTES));
            }
        }
        deliveries.keySet().retainAll(online);
        if (bytes == null) return;
        for (var delivery : deliveries.values()) {
            if (delivery.next < 0 || delivery.next * CartographyLimits.FRAGMENT_BYTES >= bytes.length) continue;
            manager.assetSendScheduler().offer(delivery, delivery.player, () -> CartographyLimits.FRAGMENT_BYTES + 512, () -> {
                if (deliveries.get(delivery.player.getUUID()) != delivery || bytes == null) return false;
                int offset = delivery.next * CartographyLimits.FRAGMENT_BYTES;
                ServerPlayNetworking.send(delivery.player, new CartographyFragmentPayload(PREVIEW, hash, delivery.next,
                    Arrays.copyOfRange(bytes, offset, Math.min(bytes.length, offset + CartographyLimits.FRAGMENT_BYTES))));
                return ++delivery.next * CartographyLimits.FRAGMENT_BYTES < bytes.length;
            });
        }
    }

    void request(UUID player, UUID identity, String requestedHash) {
        var delivery = deliveries.get(player);
        long tick = manager.server.getTickCount();
        if (!PREVIEW.equals(identity) || bytes == null || !hash.equals(requestedHash) || delivery == null
                || tick < delivery.retryAt || delivery.next >= 0 && delivery.next * CartographyLimits.FRAGMENT_BYTES < bytes.length) return;
        delivery.next = 0; delivery.retryAt = tick + 100;
    }
}
