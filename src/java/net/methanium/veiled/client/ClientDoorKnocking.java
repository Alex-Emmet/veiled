package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.methanium.veiled.network.payload.KnockTargetsPayload;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;

/** Only published match entrances need Adventure-mode attack forwarding. */
public final class ClientDoorKnocking {
    private static KnockTargetsPayload targets;

    private ClientDoorKnocking() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(KnockTargetsPayload.TYPE,
            (payload, context) -> context.client().execute(() -> targets = payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> targets = null);
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (!level.isClientSide() || player.isSpectator() || player.mayBuild() || targets == null
                    || !level.dimension().identifier().equals(targets.dimension()) || !targets.targets().contains(pos)
                    || !player.isWithinBlockInteractionRange(pos, 0.0)
                    || !(level.getBlockState(pos).getBlock() instanceof DoorBlock)) return InteractionResult.PASS;
            return InteractionResult.SUCCESS;
        });
    }
}
