package net.methanium.veiled.server.match;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PositionConstraint;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.minecraft.server.level.ServerPlayer;

public final class MinecraftMovementPort implements PlayerMovementPort {
    private final MinecraftMatchHost host;
    private final java.util.Map<UUID, Vec3> lastValidPositions = new java.util.HashMap<>();

    public MinecraftMovementPort(MinecraftMatchHost host) { this.host = host; }

    @Override
    public void teleport(UUID id, PositionRegion region) {
        ServerPlayer player = host.player(id);
        if (player != null) host.teleport(player, region);
    }

    @Override
    public boolean online(UUID id) { return host.player(id) != null; }

    @Override
    public boolean inside(UUID id, PositionConstraint constraint) {
        ServerPlayer player = host.player(id);
        if (player == null) return false;
        return switch (constraint) {
            case PositionConstraint.Region region -> insideRegion(player, region.region());
            case PositionConstraint.Room room -> player.level() == host.runtimeLevel()
                && room.room().equals(host.acoustics().locateNightRoom(player));
        };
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
    public void clearValidPosition(UUID id) { lastValidPositions.remove(id); }

    @Override
    public void restoreLastValidPosition(UUID id, PositionRegion fallback) {
        ServerPlayer player = host.player(id);
        if (player == null) return;
        Vec3 previous = lastValidPositions.get(id);
        if (previous == null) host.teleport(player, fallback);
        else player.teleportTo(host.runtimeLevel(), previous.x, previous.y, previous.z, java.util.Set.of(),
            player.getYRot(), player.getXRot(), false);
        player.setDeltaMovement(Vec3.ZERO);
    }

    @Override
    public void pullToward(UUID id, PositionRegion region, double strength) {
        ServerPlayer player = host.player(id);
        if (player != null) MinecraftPlayerAdapter.pullToward(player, region, strength);
    }
}
