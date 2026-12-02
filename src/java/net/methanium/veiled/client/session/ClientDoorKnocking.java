package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.methanium.veiled.network.payload.gameplay.spatial.KnockDoorPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.KnockAvailabilityPayload;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/** Only published match entrances need Adventure-mode attack forwarding. */
public final class ClientDoorKnocking {
    private static KnockAvailabilityPayload availability;

    private ClientDoorKnocking() {}

    public static void clearAvailability() {
        availability = null;
    }

    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(KnockAvailabilityPayload.TYPE,
            (payload, context) -> context.client().execute(() -> availability = payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> availability = null);
        // Adventure's vanilla restriction runs before startDestroyBlock's attack callback in 26.3.
        ClientPreAttackCallback.EVENT.register((client, player, clicks) -> {
            if (net.methanium.veiled.client.editor.navigation.PathEditorInput.suppressesAttack(client)
                    || clicks <= 0 || !(client.hitResult instanceof BlockHitResult hit)
                    || !canKnock(player, player.level(), hit.getBlockPos())) return false;
            ClientPlayNetworking.send(new KnockDoorPayload(hit.getBlockPos()));
            return true;
        });
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
            canKnock(player, level, pos) ? InteractionResult.SUCCESS : InteractionResult.PASS);
    }

    private static boolean canKnock(Player player, Level level, BlockPos pos) {
        return level.isClientSide() && !player.isSpectator() && !player.mayBuild() && availability != null
            && availability.enabled() && level.dimension().identifier().equals(availability.dimension())
            && player.isWithinBlockInteractionRange(pos, 0.0)
            && level.getBlockState(pos).getBlock() instanceof DoorBlock;
    }
}
