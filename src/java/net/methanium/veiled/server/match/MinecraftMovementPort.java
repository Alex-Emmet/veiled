package net.methanium.veiled.server.match;

import java.util.UUID;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticRuntime;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.CorrectionReason;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerPlayer;

public final class MinecraftMovementPort implements PlayerMovementPort {
    public enum Operation { TELEPORT, RESTORE, PULL }
    public enum NightRejection { NONE, WRONG_DIMENSION, OUTSIDE_ROOM, SEGMENT_CROSSING }
    public record Correction(Operation operation, CorrectionReason reason, NightRejection nightRejection,
            double displacement) {}
    private final MinecraftMatchHost host;
    private final java.util.Map<UUID, Vec3> lastValidPositions = new java.util.HashMap<>();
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
            observe(id, Operation.TELEPORT, reason, before.distanceTo(player.position()));
        }
    }

    @Override
    public boolean online(UUID id) { return host.player(id) != null; }

    @Override
    public boolean inside(UUID id, PositionConstraint constraint) {
        ServerPlayer player = host.player(id);
        if (player == null) return false;
        return switch (constraint) {
            case PositionConstraint.Region region -> {
                nightRejections.remove(id);
                yield insideRegion(player, region.region());
            }
            case PositionConstraint.Room room -> {
                NightRejection result = validateNightRoom(id, player, room.room());
                if (result == NightRejection.NONE) nightRejections.remove(id);
                else nightRejections.put(id, result);
                yield result == NightRejection.NONE;
            }
        };
    }

    private NightRejection validateNightRoom(UUID id, ServerPlayer player, AcousticRoomId required) {
        if (player.level() != host.runtimeLevel()) return NightRejection.WRONG_DIMENSION;
        if (!host.acoustics().occupiesNightRoom(player, required)) return NightRejection.OUTSIDE_ROOM;
        Vec3 previous = lastValidPositions.get(id);
        if (previous == null) return NightRejection.NONE;
        double upper = AcousticRuntime.nightBodyOffset(player);
        boolean inside = host.acoustics().movementStayedInNightRoom(previous, player.position(), required)
            && host.acoustics().movementStayedInNightRoom(previous.add(0, upper, 0),
                player.position().add(0, upper, 0), required);
        return inside ? NightRejection.NONE : NightRejection.SEGMENT_CROSSING;
    }

    private boolean insideRegion(ServerPlayer player, PositionRegion region) {
        if (player == null || player.level() != host.levelFor(region)) return false;
        return host.isMeetingArea(region)
            ? region.horizontalRegion().contains(player.getX(), player.getZ())
            : region.target().contains(player.getX(), player.getY(), player.getZ());
    }

    @Override
    public void rememberValidPosition(UUID id) {
        ServerPlayer player = host.player(id);
        if (player != null && player.level() == host.runtimeLevel()) lastValidPositions.put(id, player.position());
    }

    @Override
    public void clearValidPosition(UUID id) { lastValidPositions.remove(id); nightRejections.remove(id); }

    @Override
    public void pullTowardPosition(UUID id, PositionRegion fallback, CorrectionReason reason) {
        ServerPlayer player = host.player(id);
        if (player == null || player.level() != host.levelFor(fallback)) return;
        Vec3 target = lastValidPositions.getOrDefault(id, new Vec3(fallback.x(), fallback.y(), fallback.z()));
        Vec3 direction = target.subtract(player.position());
        double distance = direction.length();
        if (distance < 0.001) return;
        Vec3 velocity = direction.scale(Math.min(0.35, distance * 0.25) / distance);
        player.setDeltaMovement(velocity.x, Math.abs(direction.y) > 0.5 ? velocity.y : player.getDeltaMovement().y, velocity.z);
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
        observe(id, Operation.PULL, reason, 0);
    }

    @Override
    public void restoreLastValidPosition(UUID id, PositionRegion fallback, CorrectionReason reason) {
        ServerPlayer player = host.player(id);
        if (player == null) return;
        Vec3 before = player.position();
        Vec3 previous = lastValidPositions.get(id);
        if (previous == null) host.teleport(player, fallback);
        else player.teleportTo(host.runtimeLevel(), previous.x, previous.y, previous.z, java.util.Set.of(),
            player.getYRot(), player.getXRot(), false);
        player.setDeltaMovement(Vec3.ZERO);
        observe(id, Operation.RESTORE, reason, before.distanceTo(player.position()));
    }

    private void observe(UUID id, Operation operation, CorrectionReason reason, double displacement) {
        try {
            NightRejection rejection = reason == CorrectionReason.HARD_ASSIGNMENT
                || reason == CorrectionReason.ASSIGNMENT_PULL || reason == CorrectionReason.ASSIGNMENT_GRACE_EXPIRED
                ? nightRejections.getOrDefault(id, NightRejection.NONE) : NightRejection.NONE;
            observer.accept(new Correction(operation, reason, rejection, displacement));
        } catch (RuntimeException ignored) {
            // Diagnostics must not alter movement.
        }
    }

}
