package net.methanium.veiled.server.match;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.minecraft.server.level.ServerPlayer;

public final class MinecraftMovementPort implements PlayerMovementPort {
    private final MinecraftMatchHost host;

    public MinecraftMovementPort(MinecraftMatchHost host) { this.host = host; }

    @Override
    public void teleport(UUID id, PositionRegion region) {
        ServerPlayer player = host.player(id);
        if (player != null) host.teleport(player, region);
    }

    @Override
    public boolean online(UUID id) { return host.player(id) != null; }

    @Override
    public boolean inside(UUID id, PositionRegion region) {
        ServerPlayer player = host.player(id);
        if (player == null || player.level() != host.levelFor(region)) return false;
        double dx = player.getX() - region.x();
        double dy = player.getY() - region.y();
        double dz = player.getZ() - region.z();
        return dx * dx + dy * dy + dz * dz <= region.radius() * region.radius();
    }

    @Override
    public void pullToward(UUID id, PositionRegion region, double strength) {
        ServerPlayer player = host.player(id);
        if (player != null) MinecraftPlayerAdapter.pullToward(player, region, strength);
    }
}
