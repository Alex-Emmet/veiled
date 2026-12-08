package net.methanium.veiled.server;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.command.CommandAccess;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.world.SelectedMapSource;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.network.VeiledNetworking;
import net.methanium.veiled.server.connection.MinecraftPlayerAdapter;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.server.diagnostic.OperationContext;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.PublicLobbyRuntime;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.spatial.VoiceContributionLease;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

public final class MapPreviewCoordinator {
    public record PreviewDiagnostics(int pending, int active, int deferred, int cancelled) {}

    record Inputs(net.minecraft.server.MinecraftServer server, Runnable requireWaiting, boolean hosted,
            net.methanium.veiled.map.authoring.MapAdministrationService editors,
            net.methanium.veiled.map.runtime.MapEditorWorldController editorWorlds,
            net.methanium.veiled.map.persistence.MapRepository maps, net.methanium.veiled.infrastructure.world.api.PreviewWorlds worlds,
            net.methanium.veiled.server.lobby.LobbyReleaseStore releases,
            net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes) {}

    private enum Phase { PREPARING, ADMITTED, RETIRING, SETTLED }

    private static final class Preview {
        final ServerPlayer player;
        final SpatialContextId context;
        Phase phase = Phase.PREPARING;
        RuntimeCreation creation;
        CompletableFuture<Void> ready;
        RuntimeMap runtime;
        PublicLobbyRuntime compiled;
        AutoCloseable pin;
        VoiceContributionLease voice;
        boolean cancelled;
        boolean cancellationRequested;
        boolean worldReleased;
        boolean evacuate;

        Preview(ServerPlayer player, SpatialContextId context) {
            this.player = player;
            this.context = context;
        }
    }

    private final Inputs inputs;
    private final Map<UUID, Preview> current = new HashMap<>();
    private final Map<SpatialContextId, Preview> retiring = new LinkedHashMap<>();

    MapPreviewCoordinator(Inputs inputs) { this.inputs = inputs; }

    public PreviewDiagnostics diagnostics() {
        int pending = 0;
        for (var preview : current.values()) if (preview.phase == Phase.PREPARING) pending++;
        int cancelled = 0;
        for (var preview : retiring.values()) if (preview.cancelled) cancelled++;
        return new PreviewDiagnostics(pending, current.size() - pending, retiring.size(), cancelled);
    }

    public void gotoMap(UUID playerId, String id) {
        if (!inputs.server().isSameThread()) throw new IllegalStateException("Preview request outside server thread");
        ServerPlayer player = inputs.server().getPlayerList().getPlayer(playerId);
        if (player == null || player.isRemoved()) throw new IllegalArgumentException("Player is offline");
        requireAuthority(player);

        MapDefinition map = inputs.maps().get(id);
        if (map == null) throw new IllegalArgumentException("Unknown map: " + id);
        var source = SelectedMapSource.publication(inputs.maps(), map).orElse(null);
        requireUsableMapWorld(map);

        releaseMapPreview(playerId);
        var preview = new Preview(player, SpatialContextId.create());
        current.put(playerId, preview);
        try {
            CompletableFuture<LobbyRelease> release = CompletableFuture.completedFuture(null);
            if (map.kind() == MapKind.LOBBY) {
                preview.pin = inputs.worlds().artifactPins().pin(map.worldTemplateId(), map.artifactRevision());
                preview.voice = VoiceRoutingRegistry.forServer(inputs.server()).open(preview.context);
                String snapshot = "preview-" + preview.context.value();
                release = inputs.worlds().submitArtifact(PerformanceStage.ACOUSTIC_ARTIFACT_READ,
                    () -> source == null ? inputs.releases().previewSnapshot(snapshot, map)
                        : inputs.releases().previewSnapshot(snapshot, map, source.publicationId()));
            }
            preview.ready = release.thenComposeAsync(verified -> {
                requirePreparing(preview);
                preview.creation = inputs.worlds().openPreviewWorld(map, playerId, source);
                return preview.creation.result().thenComposeAsync(ignored -> {
                    requirePreparing(preview);
                    preview.runtime = preview.creation.take();
                    if (verified == null) return inputs.worlds().preparePreviewWorld(preview.runtime);
                    return inputs.worlds().prepareCompiledPreview(preview.runtime, verified, preview.context, preview.voice.sink())
                        .thenAcceptAsync(prepared -> {
                            requirePreparing(preview);
                            preview.compiled = new PublicLobbyRuntime(prepared, verified, SpatialContextKind.PREVIEW);
                        }, inputs.server());
                }, inputs.server());
            }, inputs.server());
        } catch (RuntimeException failure) {
            retireAfterFailure(preview, failure);
            throw failure;
        }
    }

    private void requireAuthority(ServerPlayer player) {
        if (!CommandAccess.administrator(player.createCommandSourceStack()))
            throw VeiledOperationException.translated("error.veiled.permission_denied");
        inputs.requireWaiting().run();
        if (inputs.hosted()) throw VeiledOperationException.translated("error.veiled.map.private_preview_unavailable");
        var id = player.getUUID();
        if (inputs.editors().hasActiveSession(id) || inputs.editorWorlds().hasPendingPreparation(id))
            throw VeiledOperationException.translated("error.veiled.map.preview_requires_closed_editor");
    }

    private static void requirePreparing(Preview preview) {
        if (preview.phase != Phase.PREPARING) throw new CancellationException("Preview admission cancelled");
    }

    private boolean ownsCompletion(Preview preview) {
        return current.get(preview.player.getUUID()) == preview && isCurrentConnection(preview);
    }

    private void requirePreviewAdmission(Preview preview) {
        requirePreparing(preview);
        if (!ownsCompletion(preview)) throw new CancellationException("Preview admission is stale");
        requireAuthority(preview.player);
    }

    void finishPendingPreviews() {
        if (!inputs.server().isSameThread()) throw new IllegalStateException("Preview reconciliation outside server thread");
        for (var preview : List.copyOf(current.values())) {
            if (!ownsCompletion(preview)
                    || preview.phase == Phase.ADMITTED && preview.player.level() != preview.runtime.level()) {
                retire(preview);
                continue;
            }
            if (preview.phase == Phase.ADMITTED) {
                if (preview.compiled != null) preview.compiled.tick();
                if (preview.player.level() != preview.runtime.level()) retire(preview);
                continue;
            }
            if (preview.ready == null || !preview.ready.isDone()) continue;
            try {
                preview.ready.join();
                requirePreviewAdmission(preview);
                preview.evacuate = true;
                var player = preview.player;
                inputs.scenes().leave(player);
                MinecraftPlayerAdapter.teleport(player, preview.runtime.level(), preview.runtime.definition().daySpawn());
                inputs.worlds().releasePreparation(preview.runtime);
                player.setGameMode(preview.compiled == null ? GameType.CREATIVE : GameType.ADVENTURE);
                if (preview.compiled != null) preview.compiled.admit(player);
                preview.phase = Phase.ADMITTED;
                preview.evacuate = false;
            } catch (RuntimeException failure) {
                failPreview(preview, failure);
            }
        }
    }

    private void failPreview(Preview preview, RuntimeException failure) {
        boolean report = ownsCompletion(preview);
        retireAfterFailure(preview, failure);
        var player = preview.player;
        Veiled.LOGGER.error("Could not prepare map preview for {}", player.getUUID(), failure);
        if (report && isCurrentConnection(preview) && !current.containsKey(player.getUUID())) {
            try {
                VeiledNetworking.sendFailure(player, "preview_map",
                    new OperationContext("error.veiled.operation.preview_map", List.of()), failure);
            } catch (RuntimeException deliveryFailure) {
                Veiled.LOGGER.warn("Could not report map preview failure to {}", player.getUUID(), deliveryFailure);
            }
        }
    }

    private void retireAfterFailure(Preview preview, RuntimeException failure) {
        try {
            retire(preview);
        } catch (RuntimeException cleanupFailure) {
            var original = FailureCauses.unwrap(failure);
            if (cleanupFailure != failure && cleanupFailure != original) original.addSuppressed(cleanupFailure);
        }
    }

    private boolean isCurrentConnection(Preview preview) {
        return inputs.server().getPlayerList().getPlayer(preview.player.getUUID()) == preview.player && !preview.player.isRemoved();
    }

    void requireUsableMapWorld(MapDefinition map) {
        if (net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)) {
            throw VeiledOperationException.translated("error.veiled.map.legacy_world_reference",
                map.id(), map.worldTemplateId());
        }
        if (net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(inputs.maps(), map).isEmpty()
                && !inputs.worlds().templateState(map).canPrepare()) {
            throw VeiledOperationException.translated("error.veiled.map.missing_template",
                map.id(), map.worldTemplateId() + "@" + map.artifactRevision());
        }
    }

    boolean hasAnyRuntimeOrCleanup() { return !current.isEmpty() || hasDeferredCleanup(); }
    boolean hasAnyActivePreview() { return current.values().stream().anyMatch(preview -> preview.phase == Phase.ADMITTED); }
    boolean hasAnyPendingPreview() { return current.values().stream().anyMatch(preview -> preview.phase == Phase.PREPARING); }
    boolean hasDeferredCleanup() { return !retiring.isEmpty(); }

    boolean hasActivePreview(UUID playerId) {
        var preview = current.get(playerId);
        return preview != null && preview.phase == Phase.ADMITTED;
    }

    boolean hasPendingPreview(UUID playerId) {
        var preview = current.get(playerId);
        return preview != null && preview.phase == Phase.PREPARING;
    }

    public boolean hasMapPreview(UUID playerId) { return current.containsKey(playerId); }

    boolean owns(ServerPlayer player) {
        var preview = current.get(player.getUUID());
        return preview != null && preview.player == player;
    }

    void forget(ServerPlayer player) {
        var preview = current.get(player.getUUID());
        if (preview != null && preview.player == player) retire(preview);
    }

    public void exitMapPreview(UUID playerId) {
        var preview = current.get(playerId);
        if (preview == null) return;
        if (preview.phase == Phase.PREPARING) retire(preview);
        else releaseMapPreview(playerId);
    }

    void releaseMapPreview(UUID playerId) {
        var preview = current.get(playerId);
        if (preview == null) return;
        if (preview.phase == Phase.PREPARING) throw new IllegalStateException("Map preview is still loading");
        if (isCurrentConnection(preview) && preview.player.level() == preview.runtime.level()) {
            inputs.scenes().enterLobby(preview.player);
            persistPlayer(preview.player);
        }
        retire(preview);
        advanceRelease(preview, false);
    }

    void persistPlayer(ServerPlayer player) {
        ((net.methanium.veiled.mixin.persistence.PlayerListDataAccess) inputs.server().getPlayerList())
            .veiled$playerDataStorage().save(player);
    }

    private void retire(Preview preview) {
        if (preview.phase == Phase.RETIRING || preview.phase == Phase.SETTLED) return;
        preview.cancelled = preview.phase == Phase.PREPARING;
        preview.phase = Phase.RETIRING;
        retiring.put(preview.context, preview);
        current.remove(preview.player.getUUID(), preview);

        if (preview.compiled != null) {
            try {
                preview.compiled.closeCartography();
                preview.compiled.forget(preview.player);
            } catch (RuntimeException failure) {
                Veiled.LOGGER.error("Could not detach departed preview {}", preview.runtime.runtimeId(), failure);
            }
        }
        requestCancellation(preview);
    }

    private void requestCancellation(Preview preview) {
        if (preview.cancellationRequested || !preview.cancelled) return;
        try {
            if (preview.creation != null) preview.creation.cancel();
        } finally {
            if (preview.runtime != null) inputs.worlds().cancelPreparation(preview.runtime);
        }
        preview.cancellationRequested = true;
    }

    int releaseEmptyDeferredPreviews() {
        int released = 0;
        for (var preview : List.copyOf(retiring.values())) {
            try {
                if (preview.evacuate && preview.runtime != null && !preview.worldReleased) evacuatePreviewRuntime(preview.runtime);
                if (preview.runtime != null && !preview.worldReleased && !preview.runtime.level().players().isEmpty()) continue;
                if (advanceRelease(preview, false)) released++;
            } catch (RuntimeException failure) {
                Veiled.LOGGER.error("Could not release deferred preview {}", preview.context, failure);
            }
        }
        return released;
    }

    int retryDeferredPreviews() { return retryDeferredPreviews(false); }

    private int retryDeferredPreviews(boolean shuttingDown) {
        int released = 0;
        RuntimeException failure = null;
        for (var preview : List.copyOf(retiring.values())) {
            try {
                if (preview.runtime != null && !preview.worldReleased) evacuatePreviewRuntime(preview.runtime);
                if (advanceRelease(preview, shuttingDown)) released++;
            } catch (RuntimeException exception) {
                failure = MatchShutdownCoordinator.appendFailure(failure, exception);
            }
        }
        if (failure != null) throw failure;
        return released;
    }

    void evacuatePreviewRuntime(RuntimeMap runtime) {
        for (ServerPlayer player : List.copyOf(runtime.level().players())) {
            inputs.scenes().enterLobby(player);
            persistPlayer(player);
        }
    }

    boolean clearMapPreviews(ShutdownDeadline deadline) {
        for (var preview : List.copyOf(current.values())) retire(preview);
        return deadline.await(inputs.server(), () -> {
            inputs.worlds().tickRetirementDuringShutdown();
            retryDeferredPreviews(true);
            return retiring.isEmpty();
        });
    }

    private boolean advanceRelease(Preview preview, boolean shuttingDown) {
        requestCancellation(preview);
        if (preview.ready != null && !preview.ready.isDone()) return false;
        if (preview.creation != null) {
            if (preview.creation.settlementState() == java.util.concurrent.Future.State.RUNNING) return false;
            preview.creation.settled().join();
        }
        if (preview.runtime != null && !preview.worldReleased) {
            boolean released = shuttingDown ? inputs.worlds().advanceShutdownRelease(preview.runtime)
                : inputs.worlds().advanceRelease(preview.runtime);
            if (!released) return false;
            preview.worldReleased = true;
        }
        if (preview.voice != null) {
            preview.voice.close();
            preview.voice = null;
        }
        if (preview.pin != null) {
            try {
                preview.pin.close();
                preview.pin = null;
            } catch (Exception failure) {
                throw new IllegalStateException("Cannot release preview artifacts", failure);
            }
        }
        preview.phase = Phase.SETTLED;
        retiring.remove(preview.context, preview);
        return true;
    }

    Runnable retainDeferredFixture(ServerPlayer player, RuntimeMap runtime) {
        var preview = new Preview(player, SpatialContextId.create());
        preview.phase = Phase.RETIRING;
        preview.runtime = runtime;
        retiring.put(preview.context, preview);
        return () -> retiring.remove(preview.context, preview);
    }

    Runnable retainAdmittedFixture(ServerPlayer player, PublicLobbyRuntime compiled) {
        var preview = new Preview(player, compiled.prepared().acoustics().contextId());
        preview.runtime = compiled.prepared().world();
        preview.compiled = compiled;
        preview.phase = Phase.ADMITTED;
        preview.worldReleased = true;
        if (current.putIfAbsent(player.getUUID(), preview) != null) throw new IllegalStateException("Preview already owned");
        return () -> current.remove(player.getUUID(), preview);
    }

    boolean requestNavigation(ServerPlayer player, UUID context, long sequence, String hash, NavigationTransferAddress page) {
        var preview = current.get(player.getUUID());
        if (preview == null || preview.player != player || preview.phase != Phase.ADMITTED
                || preview.compiled == null || !preview.context.value().equals(context)) return false;
        preview.compiled.requestNavigation(player, context, sequence, hash, page);
        return true;
    }

    public PublicLobbyRuntime compiledRuntime(net.minecraft.world.level.Level level) {
        for (var preview : current.values()) {
            if (preview.phase == Phase.ADMITTED && preview.compiled != null && preview.runtime.level() == level)
                return preview.compiled;
        }
        return null;
    }
}
