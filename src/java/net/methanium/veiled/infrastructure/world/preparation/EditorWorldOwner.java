package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.VeiledWorldConfig;
import net.methanium.veiled.infrastructure.world.WorldLease;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.runtime.RuntimeMap;

final class EditorWorldOwner {
    private final RuntimeLeaseRegistry leases;
    private final VeiledWorldConfig config;
    private final RuntimePreparationCoordinator preparations;
    private final WorldPreparationService preparation;
    private final EditorAcousticInspections inspections;
    private final RuntimeCreator creator;
    private final Path publicationStaging;
    private final Map<String, UUID> templateEditors = new HashMap<>();

    EditorWorldOwner(RuntimeLeaseRegistry leases, VeiledWorldConfig config, RuntimePreparationCoordinator preparations,
            WorldPreparationService preparation, EditorAcousticInspections inspections, RuntimeCreator creator,
            Path publicationStaging) {
        this.leases = leases;
        this.config = config;
        this.preparations = preparations;
        this.preparation = preparation;
        this.inspections = inspections;
        this.creator = creator;
        this.publicationStaging = publicationStaging;
    }

    void released(WorldLease lease) { templateEditors.remove(lease.templateId(), lease.owner()); }

    RuntimeCreation openEditorWorld(MapDefinition map, UUID editor, PublishedMatchSource selected) {
        return openTemplate(map, editor, "editor", map.worldTemplateId(), map.artifactRevision(), selected);
    }

    RuntimeCreation openNewEditorWorld(String templateId, UUID editor, double initialRadius) {
        return openNewEditorWorld(templateId, editor, initialRadius, new WorldSource.Generated(config.newMapStemId()));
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

    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key) {
        return inspections.compile(runtime, definition, key);
    }

    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace) {
        return inspections.compile(runtime, definition, key, trace);
    }

    public CompletableFuture<MapCompilationResult> compileEditorAcoustics(RuntimeMap runtime, MapDefinition definition,
            AcousticCompilationKey key, PreparationTrace trace, NavigationCompileSource source) {
        return inspections.compile(runtime, definition, key, trace, source);
    }

    public java.util.Optional<MatchPreparationProgress> editorAcousticProgress(AcousticCompilationKey key) {
        return inspections.progress(key);
    }

    RuntimeCreation openForkEditorWorld(MapDefinition source, String newId, UUID editor, PublishedMatchSource selected) {
        MapDefinition definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, newId, source.displayName(),
            newId, source.playArea(), source.verticalBounds(), source.daySpawn(), source.playerSlots(), source.executionPositions(),
            source.gameDefaults(), 0L, source.meetingArea(), source.cartography(), 0L, source.kind(), source.spatial(),
            source.panorama(), source.paths(), source.boundaryCompilerVersion());
        return openTemplate(definition, editor, "newmap", source.worldTemplateId(), source.artifactRevision(), selected);
    }

    private RuntimeCreation openTemplate(MapDefinition map, UUID editor, String prefix, String template, long revision,
            PublishedMatchSource selected) {
        String id = reserveEditorRuntime(map.worldTemplateId(), editor, prefix);
        Runnable rejected = () -> templateEditors.remove(map.worldTemplateId(), editor);
        try {
            Function<WorldTemplateStore, WorldSource> source = store ->
                new WorldSource.Template(template, revision, store == null, false, store);
            if (selected == null) return creator.open(id, WorldPurpose.EDIT, editor, map, source.apply(null), rejected);
            return creator.open(id, WorldPurpose.EDIT, editor, map, selected, publicationStaging, source, false, rejected);
        } catch (RuntimeException | Error failure) {
            rejected.run();
            throw failure;
        }
    }

    RuntimeCreation openMigrationWorld(MapDefinition legacyMap, UUID administrator) {
        String templateId = legacyMap.id();
        String runtimeId = reserveEditorRuntime(templateId, administrator, "migration");
        try {
            MapDefinition runtimeDefinition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, legacyMap.id(),
                legacyMap.displayName(), templateId, legacyMap.playArea(), legacyMap.verticalBounds() == null
                    ? net.methanium.veiled.map.model.geometry.VerticalPlayBounds.aroundPositions(legacyMap.daySpawn(), legacyMap.meetingArea(),
                        legacyMap.playerSlots(), legacyMap.executionPositions()) : legacyMap.verticalBounds(), legacyMap.daySpawn(),
                legacyMap.playerSlots(), legacyMap.executionPositions(), legacyMap.gameDefaults(), legacyMap.revision(),
                legacyMap.meetingArea(), legacyMap.cartography(), legacyMap.artifactRevision(), legacyMap.kind(), legacyMap.spatial(), legacyMap.panorama(), legacyMap.paths(), legacyMap.boundaryCompilerVersion());
            return creator.open(runtimeId, WorldPurpose.EDIT, administrator, runtimeDefinition,
                new WorldSource.ExistingLevel(legacyMap.worldTemplateId()), () -> templateEditors.remove(templateId, administrator));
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
        return prefix + "_" + owner.toString().replace("-", "") + "_" + templateId.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_")
            + "_" + UUID.randomUUID().toString().replace("-", "");
    }
    RuntimeCreation openNewEditorWorld(String templateId, UUID editor, double initialRadius, WorldSource source) {
        String runtimeId = reserveEditorRuntime(templateId, editor, "newmap");
        try {
            var editorSpawn = config.lobbySpawn();
            MapDefinition draft = new MapDefinition(MapDefinition.CURRENT_SCHEMA, templateId, templateId,
                templateId, new CircularPlayArea(editorSpawn.x(), editorSpawn.z(), initialRadius),
                editorSpawn, java.util.List.of(), java.util.List.of(),
                net.methanium.veiled.config.model.GameConfigs.standard(), 0L);
            return creator.open(runtimeId, WorldPurpose.EDIT, editor, draft, source, () -> templateEditors.remove(templateId, editor));
        } catch (RuntimeException failure) {
            templateEditors.remove(templateId, editor);
            throw failure;
        }
    }

}
