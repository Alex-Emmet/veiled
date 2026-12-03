package net.methanium.veiled.server.connection;

import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;

import net.methanium.veiled.server.observer.*;

import net.methanium.veiled.server.*;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy.Action;
import net.methanium.veiled.server.lobby.LobbyInteractionPolicy.Decision;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.block.MountedDeviceEntity;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.receiver.inventory.PlacedItemNetworking;
import net.methanium.veiled.server.item.audio.MatchAudioDevices;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload;
import net.methanium.veiled.config.model.VeiledTicks;

public final class PlayerRestrictionHooks {
    private PlayerRestrictionHooks() {}

    public static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (!(player instanceof ServerPlayer serverPlayer)) return true;
            if (PlacedItemNetworking.isPlacedBlock(state)) return false;
            return ServerRuntime.get(serverPlayer.level().getServer()).worldAccess().canModifyWorld(serverPlayer);
        });
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(level instanceof ServerLevel serverLevel)) {
                var stack = player.getItemInHand(hand);
                var kind = VeiledItems.kind(stack.getItem());
                return stack.has(VeiledItems.ITEM_INSTANCE) && MatchAudioDevices.isMountable(kind)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            if (net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protectedForSave(serverLevel)) return InteractionResult.FAIL;
            if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
            var manager = ServerRuntime.get(serverLevel.getServer());
            if (manager.isPreparingMatchLevel(serverLevel)) return InteractionResult.FAIL;
            var lobbyDecision = LobbyInteractionPolicy.decide(manager, serverPlayer, Action.USE_BLOCK, hit.getBlockPos());
            if (lobbyDecision != Decision.DELEGATE) return lobbyDecision == Decision.ALLOW ? InteractionResult.PASS : InteractionResult.FAIL;
            if (manager.privateWaitingRestricted(serverPlayer)) return InteractionResult.FAIL;
            if (!ObserverInteractionPolicy.mayInteract(serverPlayer, manager)) {
                manager.observerInteractions().portalFeedback().sendIfApplicable(serverPlayer, hit.getBlockPos());
                return InteractionResult.FAIL;
            }
            BlockPos pos = hit.getBlockPos();
            var state = level.getBlockState(pos);
            if (requiresPortalAuthorization(state) && manager.matchPortals().destinationPending(serverPlayer))
                return InteractionResult.FAIL;
            if (ObserverInteractionPolicy.administrator(serverPlayer, manager)) return InteractionResult.PASS;
            var expected = manager.session();
            try {
                InteractionResult placedItemResult = PlacedItemNetworking.useOnBlock(serverPlayer, serverLevel, hand, hit);
                if (placedItemResult != InteractionResult.PASS) return placedItemResult;
                InteractionResult toolResult = manager.matchPortals().useMatchDoorTool(serverPlayer, serverLevel, hand, hit);
                if (toolResult != InteractionResult.PASS) return toolResult;
            } catch (ItemCommitFailureException failure) {
                manager.recordItemCommitFault(expected, failure);
                return InteractionResult.FAIL;
            }
            if (!requiresPortalAuthorization(state)) return InteractionResult.PASS;
            var decision = manager.matchPortals().portalInteractionDecision(serverPlayer, serverLevel, pos);
            if (decision == net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ALLOW
                    || decision == net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.UNRESTRICTED)
                return manager.matchPortals().operateMatchPortal(serverPlayer, serverLevel, hit);
            var portals = MatchPortalStateController.in(serverLevel);
            String message = decision == net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.NIGHT_LOCKED
                ? "message.veiled.portal.night_locked"
                : portals != null && portals.isWedged(pos) ? "message.veiled.device.wedge_held" : "message.veiled.portal.access_denied";
            ServerPlayNetworking.send(serverPlayer, new InteractionFeedbackPayload(
                manager.session() == null ? null : manager.session().matchId().value(), message, VeiledTicks.seconds(3)));
            return InteractionResult.FAIL;
        });
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) -> {
            if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
            var manager = ServerRuntime.find(serverPlayer.level().getServer());
            if (LobbyInteractionPolicy.denies(manager, serverPlayer, Action.USE_ITEM)) return InteractionResult.FAIL;
            if (interactionBlocked(serverPlayer)) return InteractionResult.FAIL;
            if (manager != null && MatchPhysicalAccess.duringFreeDay(manager, manager.session(), serverPlayer)) {
                var devices = manager.audioDevices();
                try {
                    if (devices != null && devices.useRecorder(serverPlayer, hand)) return InteractionResult.SUCCESS;
                } catch (ItemCommitFailureException failure) {
                    manager.recordItemCommitFault(manager.session(), failure);
                    return InteractionResult.FAIL;
                }
            }
            return InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(player instanceof ServerPlayer serverPlayer))
                return entity instanceof MountedDeviceEntity ? InteractionResult.SUCCESS : InteractionResult.PASS;
            var manager = ServerRuntime.get(serverPlayer.level().getServer());
            if (LobbyInteractionPolicy.denies(manager, serverPlayer, Action.USE_ENTITY) || interactionBlocked(serverPlayer))
                return InteractionResult.FAIL;
            var expected = manager.session();
            try {
                if (entity instanceof MountedDeviceEntity device)
                    return PlacedItemNetworking.useMounted(serverPlayer, hand, device, hit == null ? null : hit.getLocation(), false);
                return net.methanium.veiled.network.receiver.photography.FingerprintNetworking.investigate(serverPlayer, entity, hand)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
            } catch (ItemCommitFailureException failure) {
                manager.recordItemCommitFault(expected, failure);
                return InteractionResult.FAIL;
            }
        });
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (player instanceof ServerPlayer serverPlayer) {
                var manager = ServerRuntime.get(serverPlayer.level().getServer());
                if (LobbyInteractionPolicy.denies(manager, serverPlayer, Action.ATTACK_ENTITY) || interactionBlocked(serverPlayer))
                    return InteractionResult.FAIL;
                if (entity instanceof MountedDeviceEntity device)
                    return PlacedItemNetworking.useMounted(serverPlayer, hand, device, null, true);
                if (manager.observers().adminObserver(player.getUUID()) && entity instanceof ServerPlayer target
                        && manager.session() != null && manager.session().findPlayer(target.getUUID()) != null)
                    return InteractionResult.FAIL;
            }
            if (entity instanceof ServerPlayer target && !target.canHarmPlayer(player)) return InteractionResult.FAIL;
            return level instanceof ServerLevel serverLevel
                && net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protectedForSave(serverLevel)
                ? InteractionResult.FAIL : InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (player instanceof ServerPlayer serverPlayer && (interactionBlocked(serverPlayer)
                    || requiresPortalAuthorization(level.getBlockState(pos))
                        && ServerRuntime.get(serverPlayer.level().getServer()).matchPortals().destinationPending(serverPlayer)))
                return InteractionResult.FAIL;
            if (player.isSpectator() || player.mayBuild()
                    || !(level.getBlockState(pos).getBlock() instanceof DoorBlock)) return InteractionResult.PASS;
            if (player instanceof ServerPlayer serverPlayer) {
                return ServerRuntime.get(serverPlayer.level().getServer()).matchPortals().knockOnMatchDoor(serverPlayer, pos)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
            }
            return InteractionResult.PASS;
        });
    }

    private static boolean interactionBlocked(ServerPlayer player) {
        var manager = ServerRuntime.get(player.level().getServer());
        return net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protectedForSave(player.level())
            || manager.isPreparingMatchLevel(player.level())
            || manager.privateWaitingRestricted(player)
            || !ObserverInteractionPolicy.mayInteract(player, manager);
    }

    public static boolean requiresPortalAuthorization(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock
            || state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock;
    }

}
