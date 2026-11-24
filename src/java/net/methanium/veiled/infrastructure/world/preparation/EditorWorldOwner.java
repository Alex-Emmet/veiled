package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldHostDiagnostics;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.runtime.DynamicDimensionBackend;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationCoordinator;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

final class EditorWorldOwner {
    private final MinecraftServer server;
    private final net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases;
    private final VeiledWorldConfig config;
    private final RuntimePreparationCoordinator preparations;
    private final WorldPreparationService preparation;
    private final EditorAcousticInspections inspections;
    private final RuntimeWorldAcquisition acquire;
    private final Map<String, UUID> templateEditors = new HashMap<>();
    EditorWorldOwner(MinecraftServer server, net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry leases, VeiledWorldConfig config, RuntimePreparationCoordinator preparations, WorldPreparationService preparation, EditorAcousticInspections inspections, RuntimeWorldAcquisition acquire) {
        this.server = server;
        this.leases = leases;
        this.config = config;
        this.preparations = preparations;
        this.preparation = preparation;
        this.inspections = inspections;
        this.acquire = acquire;
    }
    private CompletableFuture<RuntimeMap> acquireAsync(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source) { return acquire.acquire(id, purpose, owner, map, source).whenCompleteAsync((runtime, failure) -> { if (failure != null) templateEditors.remove(map.worldTemplateId(), owner); }, server); }
    void released(WorldLease lease) { templateEditors.remove(lease.templateId(), lease.owner()); }
    private static String safeId(String value) { return value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_"); }
    public CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor) {
        UUID previous = templateEditors.putIfAbsent(map.worldTemplateId(), editor);
        if (previous != null) {
            throw new IllegalStateException("Template is already being edited");
        }
        String runtimeId = "editor_" + editor.toString().replace("-", "") + "_" + safeId(map.id())
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            if (leases.values().stream().anyMatch(lease -> lease.purpose() == WorldPurpose.EDIT
                    && map.worldTemplateId().equals(lease.templateId()))) {
                throw new IllegalStateException("Template already has an editor world");
            }
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, map,
                new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), true));
        } catch (RuntimeException failure) {
            templateEditors.remove(map.worldTemplateId(), editor);
            throw failure;
        }
    }

    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius) {
        return createNewEditorWorldAsync(templateId, editor, initialRadius, new WorldSource.Generated(config.newMapStemId()));
    }

    public CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime) {
        return preparations.prepareEditorWorld(runtime);
    }

    public net.methanium.veiled.map.model.position.PositionRegion finishNewEditorWorld(RuntimeMap runtime) {
        leases.require(runtime, WorldPurpose.EDIT);
        return preparation.prepareNewEditor(runtime.level(), runtime.definition().daySpawn());
    }

    public void invalidateEditorAcoustics(String runtimeId) {
        inspections.invalidate(runtimeId, () -> {
            var lease = leases.get(runtimeId);
            return lease == null ? null : lease.level();
        });
    }

    public void invalidateEditorGeometry() {
        for (var lease : java.util.List.copyOf(leases.values()))
            if (lease.purpose() == WorldPurpose.EDIT) invalidateEditorAcoustics(lease.id());
    }

    public CompletableFuture<AcousticTopology> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        return inspections.compile(runtime, definition, key);
    }

    public java.util.Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key) {
        return inspections.progress(key);
    }

    public CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor) {
        if (templateEditors.putIfAbsent(newId, editor) != null) {
            throw new IllegalStateException("Template is already being edited");
        }
        String runtimeId = "newmap_" + editor.toString().replace("-", "") + "_" + safeId(newId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
        try {
            MapDefinition definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, newId, source.displayName(),
                newId, source.playArea(), source.verticalBounds(), source.daySpawn(), source.playerSlots(), source.executionPositions(),
                source.gameDefaults(), 0L, source.meetingArea(), source.cartography(), 0L, source.kind(), source.spatial(), source.panorama(), source.paths(), source.boundaryCompilerVersion());
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, definition,
                new WorldSource.Template(source.worldTemplateId(), source.artifactRevision(), true));
        } catch (RuntimeException failure) {
            templateEditors.remove(newId, editor);
            throw failure;
        }
    }

    public CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition legacyMap, UUID administrator) {
        String templateId = legacyMap.id();
        String runtimeId = reserveEditorRuntime(templateId, administrator, "migration");
        try {
            MapDefinition runtimeDefinition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacyMap.id(),
                legacyMap.displayName(), templateId, legacyMap.playArea(), legacyMap.verticalBounds() == null
                    ? net.methanium.veiled.map.model.geometry.VerticalPlayBounds.aroundPositions(legacyMap.daySpawn(), legacyMap.meetingArea(),
                        legacyMap.playerSlots(), legacyMap.executionPositions()) : legacyMap.verticalBounds(), legacyMap.daySpawn(),
                legacyMap.playerSlots(), legacyMap.executionPositions(), legacyMap.gameDefaults(), legacyMap.revision(),
                legacyMap.meetingArea(), legacyMap.cartography(), legacyMap.artifactRevision(), legacyMap.kind(), legacyMap.spatial(), legacyMap.panorama(), legacyMap.paths(), legacyMap.boundaryCompilerVersion());
            return acquireAsync(runtimeId, WorldPurpose.EDIT, administrator, runtimeDefinition,
                new WorldSource.ExistingLevel(legacyMap.worldTemplateId()));
        } catch (RuntimeException failure) {
            templateEditors.remove(templateId, administrator);
            throw failure;
        }
    }

    private String reserveEditorRuntime(String templateId, UUID owner, String prefix) {
        UUID previous = templateEditors.putIfAbsent(templateId, owner);
        if (previous != null) {
            throw new IllegalStateException("Template is already being edited");
        }
        if (leases.values().stream().anyMatch(lease -> lease.purpose() == WorldPurpose.EDIT
                && templateId.equals(lease.templateId()))) {
            templateEditors.remove(templateId, owner);
            throw new IllegalStateException("Template already has an editor world");
        }
        return prefix + "_" + owner.toString().replace("-", "") + "_" + safeId(templateId)
            + "_" + UUID.randomUUID().toString().replace("-", "");
    }
    public CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double initialRadius, WorldSource source) {
        String runtimeId = reserveEditorRuntime(templateId, editor, "newmap");
        try {
            var editorSpawn = config.lobbySpawn();
            MapDefinition draft = new MapDefinition(MapDefinition.CURRENT_SCHEMA, templateId, templateId,
                templateId, new CircularPlayArea(editorSpawn.x(), editorSpawn.z(), initialRadius),
                editorSpawn, java.util.List.of(), java.util.List.of(),
                net.methanium.veiled.config.model.GameConfigs.standard(), 0L);
            return acquireAsync(runtimeId, WorldPurpose.EDIT, editor, draft, source);
        } catch (RuntimeException failure) {
            templateEditors.remove(templateId, editor);
            throw failure;
        }
    }

}
