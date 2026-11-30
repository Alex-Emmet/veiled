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
            if (!currentContext(level, payload)) return;
            if (current != null && current.contextId().equals(payload.contextId())
                    && current.contextSequence() == payload.contextSequence() && current.revision() >= payload.revision()) return;
            current = payload;
        });
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> current = null);
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> current = null);
    }

    public static int proxyHands() { return handsWithProxyState(true); }
    public static int fillHands() { return handsWithProxyState(false); }

    private static boolean currentContext(ClientLevel level, LocalLanternProxyPayload payload) {
        var spatial = ClientSpatialState.context();
        return level != null && level.dimension().identifier().equals(payload.dimension())
            && spatial != null && spatial.kind() == SpatialContextKind.MATCH
            && spatial.dimension().equals(payload.dimension().toString())
            && spatial.id().value().equals(payload.contextId())
            && ClientSpatialState.matches(spatial.id(), payload.contextSequence());
    }

    private static int handsWithProxyState(boolean proxyInstalled) {
        var payload = current;
        var view = ClientGameState.view();
        if (payload == null || view == null || !view.matchId().equals(payload.matchId())) return 0;

        var client = Minecraft.getInstance();
        var player = client.player;
        var level = client.level;
        if (player == null || player.isSpectator() || client.getCameraEntity() != player
                || !view.selfId().equals(player.getUUID()) || !currentContext(level, payload)) return 0;

        int hands = 0;
        for (var exposure : payload.exposures()) {
            if (!represents(player.getItemInHand(exposure.hand()), exposure)) continue;

            var position = exposure.proxyPosition();
            boolean installed = position != null && level.hasChunk(position.getX() >> 4, position.getZ() >> 4)
                && level.getBlockState(position).equals(Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15));
            if (installed == proxyInstalled) {
                hands |= exposure.hand() == InteractionHand.MAIN_HAND ? 1 : 2;
            }
        }
        return hands;
    }

    private static boolean represents(ItemStack stack, LocalLanternProxyPayload.Exposure exposure) {
        Long revision = stack.get(VeiledItems.ITEM_REVISION);
        return stack.getItem() == VeiledItems.LANTERN && revision != null && revision == exposure.itemRevision()
            && exposure.lanternId().toString().equals(stack.get(VeiledItems.ITEM_INSTANCE));
    }
}
