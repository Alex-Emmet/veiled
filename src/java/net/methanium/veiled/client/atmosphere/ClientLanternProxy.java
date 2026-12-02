package net.methanium.veiled.client.atmosphere;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.gameplay.spatial.LocalLanternProxyPayload;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;

public final class ClientLanternProxy {
    private static LocalLanternProxyPayload current;

    private ClientLanternProxy() {}

    public static void register() {
        ClientPayloadDispatch.register(LocalLanternProxyPayload.TYPE, (payload, context) -> {
            var level = context.client().level;
            if (!currentContext(level, payload.contextId(), payload.contextSequence(), payload.dimension())) return;
            if (current != null && current.contextId().equals(payload.contextId())
                    && current.contextSequence() == payload.contextSequence() && current.revision() >= payload.revision()) return;
            current = payload;
        });
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> clear());
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> clear());
    }

    public static int proxyHands() { return handsWithProxyState(true); }
    public static int fillHands() { return handsWithProxyState(false); }

    private static void clear() {
        current = null;
        ClientLanternEmitters.clear();
    }

    static boolean currentContext(ClientLevel level, java.util.UUID contextId, long sequence, Identifier dimension) {
        var spatial = ClientSpatialState.context();
        return level != null && level.dimension().identifier().equals(dimension)
            && spatial != null && spatial.kind() == SpatialContextKind.MATCH
            && spatial.dimension().equals(dimension.toString())
            && spatial.id().value().equals(contextId) && ClientSpatialState.matches(spatial.id(), sequence);
    }

    static LocalLanternProxyPayload exposureForCurrentPlayer(Minecraft client) {
        var payload = current;
        var view = ClientGameState.view();
        var player = client.player;
        if (payload == null || view == null || !view.matchId().equals(payload.matchId())
                || player == null || player.isSpectator() || client.getCameraEntity() != player
                || player.getId() != payload.entityNetworkId()
                || !view.selfId().equals(player.getUUID())
                || !currentContext(client.level, payload.contextId(), payload.contextSequence(), payload.dimension())) return null;
        return payload;
    }

    private static int handsWithProxyState(boolean proxyInstalled) {
        var client = Minecraft.getInstance();
        var payload = exposureForCurrentPlayer(client);
        if (payload == null) return 0;

        int hands = 0;
        for (var exposure : payload.exposures()) {
            if (represents(client.player.getItemInHand(exposure.hand()), exposure)
                    && installed(client.level, exposure.proxyPosition()) == proxyInstalled) {
                hands |= exposure.hand() == InteractionHand.MAIN_HAND ? 1 : 2;
            }
        }
        return hands;
    }

    static boolean installed(ClientLevel level, BlockPos position) {
        return position != null && level.hasChunk(position.getX() >> 4, position.getZ() >> 4)
            && level.getBlockState(position).equals(Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15));
    }

    static boolean represents(ItemStack stack, LocalLanternProxyPayload.Exposure exposure) {
        return represents(stack, exposure.lanternId(), exposure.itemRevision());
    }

    static boolean represents(ItemStack stack, java.util.UUID itemId, long itemRevision) {
        Long revision = stack.get(VeiledItems.ITEM_REVISION);
        return stack.getItem() == VeiledItems.LANTERN && revision != null && revision == itemRevision
            && itemId.toString().equals(stack.get(VeiledItems.ITEM_INSTANCE));
    }
}
