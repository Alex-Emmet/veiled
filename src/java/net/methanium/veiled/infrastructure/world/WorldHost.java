package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.server.lifecycle.DrainOutcome;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.infrastructure.world.preparation.MatchPreparationProgress;
import net.methanium.veiled.infrastructure.world.preparation.PreparationLimits;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.infrastructure.world.preparation.PreparedSpatialRuntime;
import net.methanium.veiled.infrastructure.world.runtime.DynamicWorldDiagnostics;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.game.session.state.MatchId;

public interface WorldHost extends net.methanium.veiled.infrastructure.world.api.LobbyWorlds, net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds, net.methanium.veiled.infrastructure.world.api.PublicationWorlds, net.methanium.veiled.infrastructure.world.api.MatchWorlds, net.methanium.veiled.infrastructure.world.api.PreviewWorlds, net.methanium.veiled.infrastructure.world.api.WorldDiagnostics, net.methanium.veiled.infrastructure.world.api.RecoveryWorlds, net.methanium.veiled.infrastructure.world.api.EditorWorlds, net.methanium.veiled.infrastructure.world.api.MapWorlds {
    default WorldLocation waitingAnchor() { return lobby(); }
    default void tick() {}
    default void shutdown() {}
    default long shutdownBudgetMillis() { return VeiledWorldConfig.DEFAULT_SHUTDOWN_MILLIS; }
    default void beginShutdown() {}
    default DrainOutcome finishShutdown(ShutdownDeadline deadline) { return DrainOutcome.settled("world host"); }
    void invalidateEditorGeometry();
    CompletableFuture<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> inspectEditorAcoustics(
            RuntimeMap runtime, MapDefinition definition, net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey key);
    WorldLocation lobby();
    default WorldLocation recoveryLocation() { return waitingAnchor(); }
    default void leaveScene(net.minecraft.server.level.ServerPlayer player) {}
    default void enterLobby(net.minecraft.server.level.ServerPlayer player) {
        net.methanium.veiled.server.connection.PlayerSafetyPolicy.enforce(player);
        net.methanium.veiled.server.runtime.InventoryPolicy.clear(player);
        player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
        var destination = recoveryLocation();
        net.methanium.veiled.server.connection.MinecraftPlayerAdapter.teleport(player, destination.level(), destination.position());
    }
    WorldState templateState(MapDefinition map);
    RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId);
    RuntimeMap createEditorWorld(MapDefinition map, UUID editor);
    RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer);
    RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius);
    RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source);
    RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor);
    RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator);
    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime);
    PositionRegion finishNewEditorWorld(RuntimeMap runtime);
    CompletableFuture<PreparedMatchRuntime> prepareMatchWorld(RuntimeMap runtime);
    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime);
    void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    CompletableFuture<Void> publishEditorWorldAsync(RuntimeMap editorWorld, MapDefinition definition);
    void discardPublishedRevision(MapDefinition definition);
    void release(RuntimeMap runtimeMap);
    void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions, int retainedUnreferencedRevisions);
}
