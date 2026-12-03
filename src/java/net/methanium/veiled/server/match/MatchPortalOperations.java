package net.methanium.veiled.server.match;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.minecraft.server.level.ServerPlayer;

public final class MatchPortalOperations {
    private final Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> activeMatch;
    private final Predicate<GameSession> playerInputsAllowed;
    private final Predicate<UUID> observing;

    public MatchPortalOperations(Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> activeMatch,
            Predicate<GameSession> playerInputsAllowed, Predicate<UUID> observing) {
        this.activeMatch = activeMatch;
        this.playerInputsAllowed = playerInputsAllowed;
        this.observing = observing;
    }

    public boolean destinationPending(ServerPlayer player) {
        return destinationPending(activeMatch.get(), player);
    }

    private static boolean destinationPending(net.methanium.veiled.server.lifecycle.ActiveMatch active, ServerPlayer player) {
        return active != null && active.runtimeMap().level() == player.level()
            && active.session().host() instanceof MinecraftMatchHost host && host.portalDestinationPending(player);
    }

    public boolean mayUseMatchPortal(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos) {
        return mayUseMatchPortal(player, level, pos, player.position());
    }

    public boolean mayUseMatchPortal(ServerPlayer player, net.minecraft.server.level.ServerLevel level,
            net.minecraft.core.BlockPos pos, net.minecraft.world.phys.Vec3 openingPosition) {
        var decision = portalInteractionDecision(player, level, pos, openingPosition);
        return decision == net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ALLOW
            || decision == net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
    }

    public net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision portalInteractionDecision(
            ServerPlayer player, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        return portalInteractionDecision(player, level, pos, player.position());
    }

    public net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision portalInteractionDecision(
            ServerPlayer player, net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos,
            net.minecraft.world.phys.Vec3 openingPosition) {
        var active = activeMatch.get();
        if (active == null || active.runtime().world().level() != level || active.portalAccess() == null)
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        if (!playerInputsAllowed.test(active.session()) || destinationPending(active, player))
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ACCESS_DENIED;
        if (active.portalStates() != null && active.portalStates().isNightLocked(pos))
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.NIGHT_LOCKED;
        if (active.portalStates() != null && active.portalStates().holdsWedge(pos))
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ACCESS_DENIED;
        if (active.session().phase() != net.methanium.veiled.game.session.state.MatchPhase.FREE_DAY
                && active.session().phase() != net.methanium.veiled.game.session.state.MatchPhase.RETURN_HOME)
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        if (!active.portalAccess().isProtectedBoundary(pos))
            return net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.UNRESTRICTED;
        boolean allowed = active.portalStates() != null
            ? active.portalStates().mayOperate(player, pos, openingPosition, active.portalAccess())
            : active.portalAccess().mayOperate(player, pos, openingPosition);
        return allowed ? net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ALLOW
            : net.methanium.veiled.infrastructure.acoustic.access.PortalInteractionDecision.ACCESS_DENIED;
    }

    public boolean knockOnMatchDoor(ServerPlayer player, net.minecraft.core.BlockPos pos) {
        if (observing.test(player.getUUID())) return false;
        var active = activeMatch.get();
        if (active == null || !playerInputsAllowed.test(active.session()) || active.portalAccess() == null
                || destinationPending(active, player) || active.runtime().world().level() != player.level()
                || !player.isWithinBlockInteractionRange(pos, 0.0)) return false;
        return active.portalAccess().knock(player, pos);
    }

    public net.minecraft.world.InteractionResult operateMatchPortal(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.BlockHitResult hit) {
        var active = activeMatch.get();
        if (active == null || !playerInputsAllowed.test(active.session()) || active.runtimeMap().level() != level
                || active.portalStates() == null || active.portalAccess() == null)
            return net.minecraft.world.InteractionResult.PASS;
        if (destinationPending(active, player)) return net.minecraft.world.InteractionResult.FAIL;
        return active.portalStates().operate(player, hit, active.portalAccess());
    }

    public net.minecraft.world.InteractionResult useMatchDoorTool(ServerPlayer player,
            net.minecraft.server.level.ServerLevel level, net.minecraft.world.InteractionHand hand,
            net.minecraft.world.phys.BlockHitResult hit) {
        var active = activeMatch.get();
        if (active != null && active.runtimeMap().level() == level && !playerInputsAllowed.test(active.session()))
            return net.minecraft.world.InteractionResult.FAIL;
        return net.methanium.veiled.server.item.physical.DoorToolService.use(player, level, hand, hit,
            active == null ? null : active.session(), active == null ? null : active.portalStates(),
            active == null ? null : active.portalAccess(), active == null ? null : active.runtimeMap().level());
    }

}
