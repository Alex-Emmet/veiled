package net.methanium.veiled.item;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.config.model.VeiledTicks;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

final class InstantDeveloperItem extends Item {
    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        var otherHand = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (VeiledItems.kind(player.getItemInHand(otherHand).getItem()) != ItemKind.CASSETTE) return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.SUCCESS;

        var manager = ServerRuntime.get(serverPlayer.level().getServer());
        var session = manager.session();
        if (!MatchPhysicalAccess.mutation(manager, session, serverPlayer)) return InteractionResult.FAIL;

        var playerId = player.getUUID();
        var matchId = session.matchId().value();
        var stacks = new ItemStackAdapter();
        var developer = stacks.validate(player.getItemInHand(hand), matchId, session.items());
        var cassette = stacks.validate(player.getItemInHand(otherHand), matchId, session.items());
        int selectedSlot = player.getInventory().getSelectedSlot();
        int developerSlot = hand == InteractionHand.MAIN_HAND ? selectedSlot : Inventory.SLOT_OFFHAND;
        int cassetteSlot = hand == InteractionHand.MAIN_HAND ? Inventory.SLOT_OFFHAND : selectedSlot;
        if (developer == null || !developer.location().equals(new ItemLocation.Held(playerId, developerSlot))
                || cassette == null || !cassette.location().equals(new ItemLocation.Held(playerId, cassetteSlot))) {
            return InteractionResult.FAIL;
        }

        try {
            if (!session.photography().developInstantly(playerId, developer.id(), cassette.id(), session.currentTick())) {
                return InteractionResult.FAIL;
            }
        } catch (ItemCommitFailureException failure) {
            manager.recordItemCommitFault(session, failure);
            return InteractionResult.FAIL;
        }

        session.host().reconcileMatchInventory(session, playerId);
        ServerPlayNetworking.send(serverPlayer, new InteractionFeedbackPayload(matchId,
            "message.veiled.photograph.developed", VeiledTicks.seconds(3)));
        return InteractionResult.SUCCESS;
    }

    InstantDeveloperItem(Properties properties) {
        super(properties);
    }
}
