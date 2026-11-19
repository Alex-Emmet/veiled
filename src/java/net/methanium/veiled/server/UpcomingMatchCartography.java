package net.methanium.veiled.server;

import net.methanium.veiled.map.cartography.validation.*;

import static net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.PREVIEW;
import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.minecraft.server.level.ServerPlayer;

/** Only published, authored cartography is shared with waiting players. */
final class UpcomingMatchCartography {
    private final net.minecraft.server.MinecraftServer server;
    private final java.util.function.Supplier<MapDefinition> selectedMap;
    private final java.util.function.Predicate<UUID> editing;
    private final java.util.function.Predicate<net.minecraft.world.level.Level> activeLevel;
    private final java.util.function.Supplier<net.methanium.veiled.server.runtime.AssetSendScheduler> assets;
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

    UpcomingMatchCartography(net.minecraft.server.MinecraftServer server, java.util.function.Supplier<MapDefinition> selectedMap,
            java.util.function.Predicate<UUID> editing, java.util.function.Predicate<net.minecraft.world.level.Level> activeLevel,
            java.util.function.Supplier<net.methanium.veiled.server.runtime.AssetSendScheduler> assets) {
        this.server = server; this.selectedMap = selectedMap; this.editing = editing;
        this.activeLevel = activeLevel; this.assets = assets;
    }

    void tick() {
        var map = selectedMap.get();
        if (selected != map) {
            selected = map; bytes = null; hash = ""; deliveries.clear();
            if (map != null && map.cartography() != null) {
                try { bytes = CartographyCodec.encode(map.cartography()); hash = CartographyCodec.hash(bytes); }
                catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Lobby cartography unavailable", failure); }
            }
        }
        var online = new HashSet<UUID>();
        for (var player : server.getPlayerList().getPlayers()) {
            if (editing.test(player.getUUID())) continue;
            if (activeLevel.test(player.level())) continue;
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
            assets.get().offer(delivery, delivery.player, () -> CartographyLimits.FRAGMENT_BYTES + 512, () -> {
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
        long tick = server.getTickCount();
        if (!PREVIEW.equals(identity) || bytes == null || !hash.equals(requestedHash) || delivery == null
                || tick < delivery.retryAt || delivery.next >= 0 && delivery.next * CartographyLimits.FRAGMENT_BYTES < bytes.length) return;
        delivery.next = 0; delivery.retryAt = tick + 100;
    }
}
