package net.methanium.veiled.server.lobby;

import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.validation.MapWorldValidator;
import net.methanium.veiled.map.validation.TerrainProbe;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.server.lobby.bootstrap.InstalledLobby;
import net.methanium.veiled.server.spatial.PlayerMovementPlan;
import net.methanium.veiled.server.spatial.ServerBoundaryCollision;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

public final class LobbyRecoveryScene {
    private final SpatialBoundaryService.Projection projection;
    private final CompiledMovementPlan compiled;

    private LobbyRecoveryScene(SpatialBoundaryService.Projection projection, CompiledMovementPlan compiled) {
        this.projection = projection;
        this.compiled = compiled;
    }

    public static LobbyRecoveryScene create(InstalledLobby installed, WorldLocation destination) {
        var map = installed.release().definition();
        var level = destination.level();
        if (map.kind() != MapKind.LOBBY || !Level.OVERWORLD.equals(level.dimension())
                || level != level.getServer().overworld() || !map.daySpawn().equals(destination.position())
                || !map.verticalBounds().equals(map.verticalBounds().clampedTo(level.getMinY(), level.getMaxY()))) {
            throw new IllegalArgumentException("Recovery requires the installed lobby's primary destination");
        }

        // Server startup can build the recovery scene before spawn chunks are resident.
        for (long chunk : TerrainProbe.standingChunks(destination.position())) {
            level.getChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        }
        MapWorldValidator.requireSafeStanding(level, destination.position());
        var context = new SpatialContextView(SpatialContextId.create(), SpatialContextKind.LOBBY_RECOVERY,
            level.dimension().identifier().toString(), map.id(), map.revision(), map.artifactRevision());
        var movement = PlayerMovementPlan.mapOnly(map);
        return new LobbyRecoveryScene(new SpatialBoundaryService.Projection(context, level, movement),
            BoundaryCompiler.compileSnapshot(movement.snapshot()));
    }

    public SpatialBoundaryService.Projection projection() { return projection; }

    public boolean accepts(ServerPlayer player) {
        return player.level() == projection.level() && ServerBoundaryCollision.acceptsPose(compiled, player);
    }
}
