package net.methanium.veiled.map;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.server.MinecraftPlayerAdapter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class LoadedWorldManager implements WorldManager {
    private final MinecraftServer server;
    private final MapWorkspaceService workspaces = new MapWorkspaceService();
    private final List<MapDefinition> allocatedWorkspaces = new ArrayList<>();

    public LoadedWorldManager(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public ServerLevel requireLoaded(String levelId) {
        ResourceKey<Level> key = ResourceKey.create(
            Registries.DIMENSION, Identifier.parse(levelId));
        ServerLevel level = server.getLevel(key);
        if (level == null) throw new IllegalStateException("Level not loaded: " + levelId);
        return level;
    }

    @Override
    public void teleportEditor(ServerPlayer player, MapDefinition map) {
        if (map.daySpawn() == null) throw new IllegalArgumentException("Map has no day spawn");
        MinecraftPlayerAdapter.teleport(player, requireLoaded(map.daySpawn().levelId()), map.daySpawn());
    }

    @Override
    public MapDefinition createMapWorkspace(String id, String displayName, ServerLevel level) {
        String levelId = level.dimension().identifier().toString();
        MapWorkspaceService.MapWorkspace workspace = workspaces.allocate(
            levelId, allocatedWorkspaces, 32, 64);
        PositionRegion workspaceOrigin = region(levelId, workspace.origin().getX(),
            workspace.origin().getY(), workspace.origin().getZ(), 3);
        allocatedWorkspaces.add(new MapDefinition(id, displayName, levelId,
            workspaceOrigin, workspaceOrigin, workspaceOrigin,
            List.of(), List.of(), List.of(), 32));
        double x = workspace.origin().getX();
        double y = 64;
        double z = 0;
        PositionRegion waiting = region(levelId, x, y, z, 3);
        PositionRegion day = region(levelId, x, y, z, 3);
        List<PositionRegion> houses = new ArrayList<>();
        List<PositionRegion> seats = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            double angle = index * Math.PI / 4;
            houses.add(region(levelId, x + 12 * Math.cos(angle), y, z + 12 * Math.sin(angle), 2));
            seats.add(region(levelId, x + 6 * Math.cos(angle), y, z + 6 * Math.sin(angle), 2));
        }
        return new MapDefinition(id, displayName, levelId, waiting, day, waiting,
            houses, seats, List.of(region(levelId, x, y, z, 2)), 32);
    }

    private static PositionRegion region(String levelId, double x, double y, double z, double radius) {
        return new PositionRegion(levelId, x, y, z, 0, 0, radius);
    }
}
