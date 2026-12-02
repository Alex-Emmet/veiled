package net.methanium.veiled.server.observer;

import net.methanium.veiled.world.spatial.ObserverPortalCollisionPolicy;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

public final class ObserverPortalFeedback {
    private final ObserverAccessSource access;

    ObserverPortalFeedback(ObserverAccessSource access) { this.access = access; }

    public void sendIfApplicable(ServerPlayer player, BlockPos position) {
        var frame = access.capture(player);
        var session = frame.session();
        var entry = frame.entry();
        if (!frame.currentConnection() || session == null || entry == null || entry.administrative()
                || !entry.matchId().equals(session.matchId()) || frame.evacuationPending()
                || !frame.currentMatchLevel() || frame.matchTerminating()
                || !ObserverPortalCollisionPolicy.isPassablePortal(player.level().getBlockState(position))) return;
        ServerPlayNetworking.send(player, new InteractionFeedbackPayload(session.matchId().value(),
            "message.veiled.observe.sneak_through", VeiledTicks.seconds(3)));
    }
}
