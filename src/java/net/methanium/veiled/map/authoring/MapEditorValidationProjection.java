package net.methanium.veiled.map.authoring;

import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.authoring.diagnostic.ValidationStamp;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.validation.MapWorldValidationJob;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class MapEditorValidationProjection {
    private final MapRepository maps;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorValidationProjection(MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this.maps = maps;
        this.editorWorlds = editorWorlds;
    }
    record CachedValidation(long draftRevision, long worldRevision, RuntimeMap runtime, long checkedTick,
            MapDefinition definition, List<ValidationIssue> compilationIssues,
            MapEditorWorkspace.CompilationDiagnostics compilationState, CheckedCartography cartography, ValidationReport terrain,
            ValidationReport report, EditorValidationEvidence evidence) {}
    private record CheckedCartography(CartographyDefinition definition, ValidationStamp stamp, ValidationReport report) {}

    private record Terrain(MapEditorWorkspace workspace, RuntimeMap runtime, MapDefinition definition,
            MapWorldValidationJob job, CompletableFuture<ValidationReport> ready, long completedTick, ValidationReport report) {
        void cancel() {
            job.cancel();
            ready.completeExceptionally(net.methanium.veiled.server.runtime.VeiledOperationException
                .translated("error.veiled.map.editor_action_stale"));
        }
    }

    private final java.util.SequencedMap<UUID, Terrain> terrainChecks = new java.util.LinkedHashMap<>();

    private Terrain terrainCheck(MapDefinition definition, MapEditorWorkspace workspace, long tick, boolean refresh) {
        RuntimeMap runtime = workspace.runtime();
        if (runtime == null || runtime.level() == null) {
            var previous = terrainChecks.remove(workspace.id());
            if (previous != null) previous.cancel();
            return null;
        }
        var id = new MapWorldValidationJob.Identity(runtime.runtimeId(), editorWorlds.worldRevision(runtime),
            workspace.document().draftRevision());
        var previous = terrainChecks.get(workspace.id());
        if (previous != null && previous.runtime() == runtime && previous.job().identity().equals(id)
                && previous.definition().sameGeometryAs(definition)
                && (previous.report() == null || !refresh && tick - previous.completedTick() < 200)) {
            return previous;
        }
        var job = new MapWorldValidationJob(runtime.level(), definition, id);
        var terrain = new Terrain(workspace, runtime, definition, job, new CompletableFuture<>(), 0, null);
        terrainChecks.put(workspace.id(), terrain);
        if (previous != null) previous.cancel();
        return terrain;
    }

    void advanceTerrain(WorldWorkBudget budget, java.util.function.Consumer<MapEditorWorkspace> updated) {
        int allowance = terrainChecks.size();
        while (allowance-- > 0 && !terrainChecks.isEmpty() && budget.canProbe()) {
            var entry = terrainChecks.firstEntry();
            terrainChecks.putLast(entry.getKey(), entry.getValue());
            var workspace = entry.getValue().workspace();
            if (workspace.participants().isEmpty() && workspace.state() != MapEditorWorkspace.State.SAVING) continue;

            long tick = entry.getValue().runtime().level().getServer().getTickCount();
            var definition = workspace.state() == MapEditorWorkspace.State.SAVING
                ? entry.getValue().definition() : workspace.document().draft().build();
            var terrain = terrainCheck(definition, workspace, tick, false);
            if (terrain == null || terrain.report() != null) continue;
            try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                    net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE)) {
                terrain.job().step(budget);
            } catch (RuntimeException failure) {
                terrainChecks.remove(workspace.id(), terrain);
                terrain.ready().completeExceptionally(failure);
                continue;
            }
            if (terrain.job().done()) {
                finishTerrain(terrain, tick);
                updated.accept(workspace);
            }
        }
    }

    private void finishTerrain(Terrain terrain, long tick) {
        var report = terrain.job().report();
        terrainChecks.put(terrain.workspace().id(), new Terrain(terrain.workspace(), terrain.runtime(), terrain.definition(),
            terrain.job(), terrain.ready(), tick, report));
        terrain.ready().complete(report);
    }

    CompletableFuture<ValidationReport> awaitTerrain(MapDefinition definition, MapEditorWorkspace workspace) {
        var runtime = workspace.runtime();
        long tick = runtime == null || runtime.level() == null ? 0 : runtime.level().getServer().getTickCount();
        var terrain = terrainCheck(definition, workspace, tick, true);
        return terrain == null ? CompletableFuture.completedFuture(null) : terrain.ready().copy();
    }

    private final Map<UUID, CachedValidation> validationCache = new HashMap<>();
    private final Map<UUID, CheckedCartography> checkedCartographies = new HashMap<>();

    void forgetWorkspace(UUID workspace) {
        checkedCartographies.remove(workspace);
        validationCache.remove(workspace);
        var terrain = terrainChecks.remove(workspace);
        if (terrain != null) terrain.cancel();
    }

    ValidationReport recordCartography(MapDefinition definition, MapEditorWorkspace workspace, ValidationReport cartography,
            ValidationReport verifiedTerrain) {
        var document = workspace.document();
        var stamp = new ValidationStamp(document.draftRevision(), editorWorlds.worldRevision(workspace.runtime()), document.cartographyRevision());
        checkedCartographies.put(workspace.id(), new CheckedCartography(definition.cartography(), stamp, cartography));
        return validation(definition, workspace, verifiedTerrain).report();
    }

    CachedValidation validation(MapDefinition definition, MapEditorWorkspace workspace) {
        return validation(definition, workspace, null);
    }

    private CachedValidation validation(MapDefinition definition, MapEditorWorkspace workspace, ValidationReport verifiedTerrain) {
        RuntimeMap runtime = workspace.runtime();
        long draftRevision = workspace.document().draftRevision();
        long worldRevision = editorWorlds.worldRevision(runtime);
        long cartographyRevision = workspace.document().cartographyRevision();
        var cartography = checkedCartographies.get(workspace.id());
        if (cartography != null && (cartography.definition() != definition.cartography()
                || cartography.stamp().cartographyRevision() != cartographyRevision)) {
            checkedCartographies.remove(workspace.id());
            cartography = null;
        }
        var compilation = workspace.compilationIssues(draftRevision, worldRevision);
        var compilationState = workspace.compilationDiagnostics();
        long tick = runtime == null || runtime.level() == null ? 0 : runtime.level().getServer().getTickCount();
        var terrain = terrainCheck(definition, workspace, tick, false);
        var worldReport = verifiedTerrain != null ? verifiedTerrain : terrain == null ? null : terrain.report();
        var previous = validationCache.get(workspace.id());
        if (previous != null && previous.draftRevision() == draftRevision
                && previous.runtime() == runtime && previous.worldRevision() == worldRevision
                && previous.cartography() == cartography && previous.terrain() == worldReport
                && previous.definition().cartography() == definition.cartography()
                && previous.definition().equals(definition) && previous.compilationIssues().equals(compilation)
                && java.util.Objects.equals(previous.compilationState(), compilationState)
                && tick - previous.checkedTick() < 200) return previous;
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE)) {
            var issues = new java.util.ArrayList<ValidationIssue>();
            var sources = new java.util.ArrayList<ValidationPass>();
            var completed = new java.util.EnumMap<ValidationPass, ValidationStamp>(ValidationPass.class);
            var stamp = new ValidationStamp(draftRevision, worldRevision, cartographyRevision);
            var definitionIssues = maps.validateDefinition(definition, false).issues();
            issues.addAll(definitionIssues);
            for (var ignoredIssue : definitionIssues) sources.add(ValidationPass.DEFINITION);
            completed.put(ValidationPass.DEFINITION, stamp);
            if (cartography != null) {
                issues.addAll(cartography.report().issues());
                for (var ignoredIssue : cartography.report().issues()) sources.add(ValidationPass.CARTOGRAPHY);
                completed.put(ValidationPass.CARTOGRAPHY, cartography.stamp());
            }
            if (worldReport != null) {
                var worldIssues = worldReport.issues();
                issues.addAll(worldIssues);
                for (var ignoredIssue : worldIssues) sources.add(ValidationPass.WORLD);
                completed.put(ValidationPass.WORLD, stamp);
            }
            if (compilationState != null) {
                var compilationStamp = new ValidationStamp(compilationState.documentRevision(),
                    compilationState.worldRevision(), compilationState.cartographyRevision());
                compilationState.completed().forEach(pass -> completed.put(pass, compilationStamp));
            }
            issues.addAll(compilation);
            for (var issue : compilation) {
                var source = issue.code().startsWith("map.optical.") ? ValidationPass.WORLD
                    : compilationState == null || compilationState.source() == null ? ValidationPass.UNKNOWN : compilationState.source();
                sources.add(source);
            }
            var report = new ValidationReport(issues);
            var evidence = new EditorValidationEvidence(stamp, completed, sources,
                workspace.document().positionalGeneration());
            var cached = new CachedValidation(draftRevision, worldRevision, runtime, tick,
                definition, compilation, compilationState, cartography, worldReport, report, evidence);
            validationCache.put(workspace.id(), cached);
            return cached;
        }
    }
}
