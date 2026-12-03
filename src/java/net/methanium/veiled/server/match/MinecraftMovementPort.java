package net.methanium.veiled.server.match;

import java.util.UUID;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.ContainmentMode;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PreparedPositionChange;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.CorrectionReason;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerPlayer;

public final class MinecraftMovementPort implements PlayerMovementPort {
    public enum Operation { TELEPORT, RESTORE }
    public enum NightRejection { NONE, WRONG_DIMENSION, OUTSIDE_ROOM, SEGMENT_CROSSING }
    public record Correction(Operation operation, CorrectionReason reason, NightRejection nightRejection,
            double displacement) {}
    // Scoped to the player object, runtime and installed plan revision; any change invalidates it.
    private record Checkpoint(ServerPlayer player, ServerLevel level, long planRevision, Vec3 position) {}
    private final MinecraftMatchHost host;
    private final java.util.Map<UUID, Checkpoint> checkpoints = new java.util.HashMap<>();
    private final java.util.Map<UUID, NightRejection> nightRejections = new java.util.HashMap<>();
    private final java.util.function.Consumer<Correction> observer;

    public MinecraftMovementPort(MinecraftMatchHost host) { this(host, ignored -> {}); }
    public MinecraftMovementPort(MinecraftMatchHost host, java.util.function.Consumer<Correction> observer) {
        this.host = host;
        this.observer = java.util.Objects.requireNonNull(observer);
    }

    @Override
    public void teleport(UUID id, PositionRegion region, CorrectionReason reason) {
        ServerPlayer player = host.player(id);
        if (player != null) {
            Vec3 before = player.position();
            host.teleport(player, region);
            host.portalDestinationPlaced(player);
            // Authoritative placement binds the destination runtime before any later movement is accepted.
            var boundaries = boundaries();
            if (boundaries != null) boundaries.refresh(player);
            observe(id, Operation.TELEPORT, reason, before.distanceTo(player.position()));
        }
    }

    @Override
    public boolean online(UUID id) { return host.player(id) != null; }

    @Override
    public boolean readyForContainment(UUID id) {
        ServerPlayer player = host.player(id);
        return player != null && player.level() == host.runtimeLevel();
    }

    @Override
    public boolean inside(UUID id, PositionConstraint constraint) {
        return inside(id, constraint, true);
    }

    @Override
    public boolean insideForPreparation(UUID id, PositionConstraint constraint) {
        return inside(id, constraint, false);
    }

    private boolean inside(UUID id, PositionConstraint constraint, boolean recordRejection) {
        ServerPlayer player = host.player(id);
        if (player == null) return false;
        return switch (constraint) {
            case PositionConstraint.Region region -> {
                if (recordRejection) nightRejections.remove(id);
                yield player.level() == host.levelFor(region.region())
                    && MatchBoundaryPolicy.insideRegion(region.region(), player.getBoundingBox(), host.runtimeDefinition().boundaryContract());
            }
            case PositionConstraint.Horizontal horizontal -> {
                if (recordRejection) nightRejections.remove(id);
                yield player.level() == host.runtimeLevel()
                    && MatchBoundaryPolicy.insideHorizontal(horizontal.region(), player.getBoundingBox(), host.runtimeDefinition().boundaryContract());
            }
            case PositionConstraint.Room room -> {
                NightRejection result = validateNightRoom(id, player, room.room());
                if (recordRejection) {
                    if (result == NightRejection.NONE) nightRejections.remove(id);
                    else nightRejections.put(id, result);
                }
                yield result == NightRejection.NONE;
            }
        };
    }

    private NightRejection validateNightRoom(UUID id, ServerPlayer player, AcousticRoomId required) {
        if (player.level() != host.runtimeLevel()) return NightRejection.WRONG_DIMENSION;
        if (!host.acoustics().occupiesNightRoom(player, required)) return NightRejection.OUTSIDE_ROOM;
        Vec3 previous = checkpoint(id, player);
        if (previous == null) return NightRejection.NONE;
        double upper = AcousticRuntime.nightBodyOffset(player);
        boolean inside = host.acoustics().movementStayedInNightRoom(previous, player.position(), required)
            && host.acoustics().movementStayedInNightRoom(previous.add(0, upper, 0),
                player.position().add(0, upper, 0), required);
        return inside ? NightRejection.NONE : NightRejection.SEGMENT_CROSSING;
    }

    @Override
    public PreparedPositionChange preparePositionState(UUID id, PositionState state) {
        return preparePositionChange(id, SpatialBoundaryService.PositionRequest.proposed(state));
    }

    @Override
    public PreparedPositionChange preparePositionRelease(UUID id) {
        return preparePositionChange(id, SpatialBoundaryService.PositionRequest.released());
    }

    private PreparedPositionChange preparePositionChange(UUID id, SpatialBoundaryService.PositionRequest request) {
        ServerPlayer player = host.player(id);
        var boundaries = boundaries();
        var prepared = player == null || boundaries == null ? null : boundaries.prepare(player, request);
        var checkpoint = checkpoints.get(id);
        var rejection = nightRejections.get(id);
        return PreparedPositionChange.once(() -> {
            if (host.player(id) != player || boundaries() != boundaries
                    || checkpoints.get(id) != checkpoint || nightRejections.get(id) != rejection)
                throw new IllegalStateException("Movement state changed during preparation");
            if (prepared != null) prepared.requireCurrent();
        }, () -> {
            if (prepared != null) prepared.install();
            clearValidPosition(id);
        }, installed -> {
            if (prepared != null) prepared.close();
        });
    }

    @Override
    public void rememberValidPosition(UUID id) {
        ServerPlayer player = host.player(id);
        if (player == null || player.level() != host.runtimeLevel()) return;
        var boundaries = boundaries();
        if (boundaries != null) {
            if (!ServerBoundaryCollision.acceptsPose(boundaries.collisionPlan(player), player)) return;
            var room = boundaries.roomCollision(player);
            if (room != null && !room.contains(player.getBoundingBox())) return;
        }
        checkpoints.put(id, new Checkpoint(player, player.level(), planRevision(player), player.position()));
    }

    @Override
    public void clearValidPosition(UUID id) { checkpoints.remove(id); nightRejections.remove(id); }

    @Override
    public void restoreLastValidPosition(UUID id, PositionRegion fallback, CorrectionReason reason) {
        ServerPlayer player = host.player(id);
        if (player == null) return;
        var beforeLevel = player.level();
        Vec3 before = player.position();
        Vec3 previous = checkpoint(id, player);
        if (previous == null) host.teleport(player, fallback);
        else player.teleportTo(host.runtimeLevel(), previous.x, previous.y, previous.z, java.util.Set.of(),
            player.getYRot(), player.getXRot(), false);
        if (beforeLevel != player.level() || !before.equals(player.position())) host.portalDestinationPlaced(player);
        player.setDeltaMovement(Vec3.ZERO);
        observe(id, Operation.RESTORE, reason, before.distanceTo(player.position()));
    }

    @Override
    public void validatePlacement(UUID id, PositionAssignment assignment) {
        ServerPlayer player = host.player(id);
        if (player == null || player.level() != host.levelFor(assignment.target()))
            throw new IllegalStateException("Placement left " + id + " outside the match runtime");
        if (!inside(id, assignment.constraint()))
            throw new IllegalStateException("Placement of " + id + " does not satisfy " + assignment.kind());
        var boundaries = boundaries();
        var active = new PositionState(0, assignment, null, assignment.containmentMode() != ContainmentMode.NONE);
        if (boundaries != null && boundaries.prospective(player, active)
                .filter(plan -> !plan.contains(ServerBoundaryCollision.body(player.getBoundingBox()))).isPresent())
            throw new IllegalStateException("Placement of " + id + " violates its prospective boundary plan");
        if (!player.level().noCollision(player))
            net.methanium.veiled.Veiled.LOGGER.warn("Placement of {} at {} overlaps world collision", id, assignment.kind());
    }

    private Vec3 checkpoint(UUID id, ServerPlayer player) {
        Checkpoint checkpoint = checkpoints.get(id);
        return checkpoint != null && checkpoint.player() == player && checkpoint.level() == player.level()
            && checkpoint.planRevision() == planRevision(player) ? checkpoint.position() : null;
    }

    private long planRevision(ServerPlayer player) {
        var boundaries = boundaries();
        return boundaries == null ? 0 : boundaries.planRevision(player);
    }

    private SpatialBoundaryService boundaries() {
        var manager = ServerRuntime.find(host.runtimeLevel().getServer());
        return manager == null ? null : manager.boundaries();
    }

    private void observe(UUID id, Operation operation, CorrectionReason reason, double displacement) {
        try {
            NightRejection rejection = reason == CorrectionReason.HARD_ASSIGNMENT || reason == CorrectionReason.ASSIGNMENT_GRACE_EXPIRED
                ? nightRejections.getOrDefault(id, NightRejection.NONE) : NightRejection.NONE;
            observer.accept(new Correction(operation, reason, rejection, displacement));
        } catch (RuntimeException ignored) {
            // Diagnostics must not alter movement.
        }
    }

}
