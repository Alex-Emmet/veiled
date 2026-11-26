package net.methanium.veiled.server;

import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.server.diagnostic.AcousticDiagnostics;

import net.methanium.veiled.server.runtime.*;

import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

public final class EditorAcousticOperations {
    private final EditorRuntimeRegistry editorRuntimes;
    private final MapAdministrationService mapAdmin;
    private final EditorInspectionWorlds worldHost;
    private final Predicate<ServerPlayer> canModifyEditorWorld;
    private final Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> activeMatch;
    private final Function<UUID, String> playerName;
    private final BiPredicate<ServerPlayer, BlockPos> mayUsePortal;

    EditorAcousticOperations(EditorRuntimeRegistry editorRuntimes, MapAdministrationService mapAdmin, EditorInspectionWorlds worldHost,
            Predicate<ServerPlayer> canModifyEditorWorld, Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> activeMatch,
            Function<UUID, String> playerName, BiPredicate<ServerPlayer, BlockPos> mayUsePortal) {
        this.editorRuntimes = editorRuntimes;
        this.mapAdmin = mapAdmin;
        this.worldHost = worldHost;
        this.canModifyEditorWorld = canModifyEditorWorld;
        this.activeMatch = activeMatch;
        this.playerName = playerName;
        this.mayUsePortal = mayUsePortal;
    }

    public void invalidateEditorAcoustics(ServerPlayer player) {
        if (!canModifyEditorWorld.test(player))
            throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
        var runtime = editorRuntimes.requireCurrent(player);
        mapAdmin.workspaceFor(player.getUUID()).requireEditable();
        editorRuntimes.markWorldChanged(player.getUUID());
        worldHost.invalidateEditorAcoustics(runtime.runtimeId());
    }

    public java.util.concurrent.CompletableFuture<List<String>> inspectEditorAcoustics(ServerPlayer player) {
        return compileCurrentEditorAcoustics(player).thenApply(topology ->
            AcousticDiagnostics.inspectEditor(mapAdmin.status(player.getUUID()).definition(), topology, player.blockPosition()));
    }

    public java.util.concurrent.CompletableFuture<Void> showEditorRoom(ServerPlayer player) {
        var selectedPosition = player.blockPosition().immutable();
        return compileCurrentEditorAcoustics(player).thenAccept(topology -> {
            int rendered = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEditorTools.showRoom(player, topology, selectedPosition);
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                "command.veiled.map.acoustic.room_rendered", rendered));
        });
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.map.model.geometry.VerticalPlayBounds> fitEditorVerticalBounds(ServerPlayer player) {
        return compileCurrentEditorAcoustics(player).thenApply(topology ->
            net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEditorTools.fitVerticalBounds(mapAdmin.status(player.getUUID()).definition(), topology));
    }

    private java.util.concurrent.CompletableFuture<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> compileCurrentEditorAcoustics(ServerPlayer player) {
        if (!canModifyEditorWorld.test(player)) throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
        var runtime = editorRuntimes.requireCurrent(player);
        var status = mapAdmin.status(player.getUUID());
        if (status == null) throw VeiledOperationException.translated("error.veiled.map.no_active_editor_session");
        long draftRevision = status.draftRevision();
        long worldRevision = editorRuntimes.worldRevision(player.getUUID());
        var definition = status.definition();
        var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.editor(runtime.runtimeId(), draftRevision, worldRevision);
        return worldHost.compileEditorAcoustics(runtime, definition, key).thenApply(MapCompilationResult::topology).thenApply(topology -> {
            var current = mapAdmin.status(player.getUUID());
            if (current == null || !current.sessionId().equals(status.sessionId())
                    || editorRuntimes.get(player.getUUID()) != runtime || current.draftRevision() != draftRevision
                    || editorRuntimes.worldRevision(player.getUUID()) != worldRevision) {
                throw VeiledOperationException.translated("error.veiled.map.stale_while_inspecting");
            }
            if (!canModifyEditorWorld.test(player)) throw VeiledOperationException.translated("error.veiled.map.editor_world_required");
            return topology;
        });
    }
    public List<String> acousticDistanceDiagnostics(ServerPlayer speaker, ServerPlayer listener) {
        return AcousticDiagnostics.distance(activeMatch.get(), playerName, mayUsePortal, speaker, listener);
    }
    public List<String> voiceRoutingDiagnostics() { return AcousticDiagnostics.voiceRouting(); }






}
