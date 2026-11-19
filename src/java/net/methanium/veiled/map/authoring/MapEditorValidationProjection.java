package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.map.validation.ValidationReport;

final class MapEditorValidationProjection {
    private final MapEditorService owner;
    private final MapRepository maps;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorValidationProjection(MapEditorService owner, MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this.owner = owner; this.maps = maps; this.editorWorlds = editorWorlds;
    }
    record CachedValidation(long draftRevision, long worldRevision, RuntimeMap runtime, long checkedTick,
            MapDefinition definition, List<net.methanium.veiled.map.validation.ValidationIssue> compilationIssues,
            MapEditorWorkspace.CompilationDiagnostics compilationState, ValidationReport report, net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence evidence) {}
    private final Map<UUID, CachedValidation> validationCache = new HashMap<>();

    void remove(UUID actor) { validationCache.remove(actor); }
    CachedValidation cached(UUID actor) { return validationCache.get(actor); }
    net.methanium.veiled.map.validation.ValidationReport validation(MapDefinition definition, UUID administrator) {
        return validation(definition, administrator, true);
    }
    net.methanium.veiled.map.validation.ValidationReport validation(MapDefinition definition, UUID administrator, boolean full) {
        RuntimeMap runtime = editorWorlds.get(administrator);
        var workspace = owner.workspaceFor(administrator);
        long draftRevision = workspace == null ? -1 : workspace.document().draftRevision();
        long worldRevision = editorWorlds.worldRevision(administrator);
        var compilation = workspace == null ? List.<net.methanium.veiled.map.validation.ValidationIssue>of()
            : workspace.compilationIssues(draftRevision, worldRevision);
        var compilationState = workspace == null ? null : workspace.compilationDiagnostics();
        long tick = runtime == null ? 0 : runtime.level().getServer().getTickCount();
        var previous = validationCache.get(administrator);
        if (!full && previous != null && previous.draftRevision() == draftRevision
                && previous.runtime() == runtime && previous.worldRevision() == worldRevision
                && previous.definition().equals(definition) && previous.compilationIssues().equals(compilation)
                && java.util.Objects.equals(previous.compilationState(), compilationState)
                && tick - previous.checkedTick() < 200) return previous.report();
        try (var ignored = net.methanium.veiled.debug.performance.PerformanceTimer.start(
                net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE)) {
            var issues = new java.util.ArrayList<net.methanium.veiled.map.validation.ValidationIssue>();
            var sources = new java.util.ArrayList<net.methanium.veiled.map.authoring.diagnostic.ValidationPass>();
            var completed = new java.util.EnumMap<net.methanium.veiled.map.authoring.diagnostic.ValidationPass,
                net.methanium.veiled.map.authoring.diagnostic.ValidationStamp>(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.class);
            long cartographyRevision = workspace == null ? -1 : workspace.document().cartographyRevision();
            var stamp = new net.methanium.veiled.map.authoring.diagnostic.ValidationStamp(draftRevision, worldRevision, cartographyRevision);
            var definitionIssues = maps.validateDefinition(definition, false).issues();
            issues.addAll(definitionIssues);
            for (var ignoredIssue : definitionIssues) sources.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.DEFINITION);
            completed.put(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.DEFINITION, stamp);
            if (full) {
                var cartographyIssues = definition.cartography() == null ? List.<net.methanium.veiled.map.validation.ValidationIssue>of()
                    : new net.methanium.veiled.map.cartography.validation.CartographyValidator().validate(definition.cartography()).issues();
                issues.addAll(cartographyIssues);
                for (var ignoredIssue : cartographyIssues) sources.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY);
                completed.put(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY, stamp);
            } else if (previous != null && previous.definition().cartography() == definition.cartography()) {
                for (int i = 0; i < previous.report().issues().size(); i++) {
                    if (previous.evidence().sources().get(i) == net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY) {
                        issues.add(previous.report().issues().get(i)); sources.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY);
                    }
                }
                var previousStamp = previous.evidence().completed().get(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY);
                if (previousStamp != null) completed.put(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.CARTOGRAPHY, previousStamp);
            }
            if (runtime != null) {
                var worldIssues = new net.methanium.veiled.map.validation.MapWorldValidator().validate(definition, runtime.level()).issues();
                issues.addAll(worldIssues);
                for (var ignoredIssue : worldIssues) sources.add(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.WORLD);
                completed.put(net.methanium.veiled.map.authoring.diagnostic.ValidationPass.WORLD, stamp);
            }
            if (compilationState != null) {
                var compilationStamp = new net.methanium.veiled.map.authoring.diagnostic.ValidationStamp(compilationState.documentRevision(),
                    compilationState.worldRevision(), compilationState.cartographyRevision());
                compilationState.completed().forEach(pass -> completed.put(pass, compilationStamp));
            }
            issues.addAll(compilation);
            for (var ignoredIssue : compilation) sources.add(compilationState == null || compilationState.source() == null
                ? net.methanium.veiled.map.authoring.diagnostic.ValidationPass.UNKNOWN : compilationState.source());
            var report = new ValidationReport(issues);
            var evidence = new net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence(stamp, completed, sources, workspace == null ? -1 : workspace.document().positionalGeneration());
            validationCache.put(administrator, new CachedValidation(draftRevision, worldRevision, runtime, tick,
                definition, compilation, compilationState, report, evidence));
            return report;
        }
    }
}
