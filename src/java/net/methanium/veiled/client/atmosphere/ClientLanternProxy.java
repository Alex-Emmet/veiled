package net.methanium.veiled.client.atmosphere;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.gameplay.spatial.LocalLanternProxyPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LightBlock;

public final class ClientLanternProxy {
    private static LocalLanternProxyPayload current;

    private ClientLanternProxy() {}

    public static void register() {
        ClientPayloadDispatch.register(LocalLanternProxyPayload.TYPE, (payload, context) -> {
            var level = context.client().level;
            if (level == null || !level.dimension().identifier().equals(payload.dimension())) return;
            if (current != null && current.matchId().equals(payload.matchId()) && current.revision() >= payload.revision()) return;
            current = payload;
        });
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> current = null);
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> current = null);
    }

    public static int proxyHands() {
        var payload = current;
        var view = ClientGameState.view();
        if (payload == null || payload.proxy() == null || view == null || !view.matchId().equals(payload.matchId())) return 0;

        var client = Minecraft.getInstance();
        var player = client.player;
        var level = client.level;
        if (player == null || player.isSpectator() || client.getCameraEntity() != player
                || !view.selfId().equals(player.getUUID()) || level == null
                || !level.dimension().identifier().equals(payload.dimension())) return 0;

        var position = payload.proxy().position();
        if (!level.hasChunk(position.getX() >> 4, position.getZ() >> 4)
                || !level.getBlockState(position).equals(Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15))) {
            return 0;
        }

        String lanternId = payload.proxy().lanternId().toString();
        int main = represents(player.getMainHandItem(), lanternId) ? 1 : 0;
        int off = represents(player.getOffhandItem(), lanternId) ? 2 : 0;
        return main | off;
    }

    private static boolean represents(ItemStack stack, String lanternId) {
        return stack.getItem() == VeiledItems.LANTERN && lanternId.equals(stack.get(VeiledItems.ITEM_INSTANCE));
    }
}
