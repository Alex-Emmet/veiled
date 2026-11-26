package net.methanium.veiled.map.authoring;

import net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence;
import net.methanium.veiled.map.authoring.diagnostic.ValidationPass;
import net.methanium.veiled.map.authoring.diagnostic.ValidationStamp;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.map.validation.ValidationReport;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class MapEditorValidationProjection {
    private final MapEditorService owner;
    private final MapRepository maps;
    private final EditorRuntimeRegistry editorWorlds;
    MapEditorValidationProjection(MapEditorService owner, MapRepository maps, EditorRuntimeRegistry editorWorlds) {
        this.owner = owner; this.maps = maps; this.editorWorlds = editorWorlds;
    }
    record CachedValidation(long draftRevision, long worldRevision, RuntimeMap runtime, long checkedTick,
            MapDefinition definition, List<ValidationIssue> compilationIssues,
            MapEditorWorkspace.CompilationDiagnostics compilationState, CheckedCartography cartography,
            ValidationReport report, EditorValidationEvidence evidence) {}
    private record CheckedCartography(CartographyDefinition definition, ValidationStamp stamp, ValidationReport report) {}

    private final Map<UUID, CachedValidation> validationCache = new HashMap<>();
    private final Map<UUID, CheckedCartography> checkedCartographies = new HashMap<>();

    void remove(UUID actor) { validationCache.remove(actor); }
    void forgetWorkspace(UUID workspace) { checkedCartographies.remove(workspace); }
    CachedValidation cached(UUID actor) { return validationCache.get(actor); }

    ValidationReport validation(MapDefinition definition, UUID administrator) {
        return validation(definition, administrator, owner.workspaceFor(administrator));
    }

    ValidationReport recordCartography(MapDefinition definition, UUID administrator, MapEditorWorkspace workspace, ValidationReport report) {
        var document = workspace.document();
        var stamp = new ValidationStamp(document.draftRevision(), editorWorlds.worldRevision(workspace.runtime()), document.cartographyRevision());
        checkedCartographies.put(workspace.id(), new CheckedCartography(definition.cartography(), stamp, report));
        UUID actor = owner.workspaceFor(administrator) == workspace ? administrator : null;
        return validation(definition, actor, workspace);
    }

    private ValidationReport validation(MapDefinition definition, UUID administrator, MapEditorWorkspace workspace) {
        RuntimeMap runtime = workspace == null ? null : workspace.runtime();
        long draftRevision = workspace == null ? -1 : workspace.document().draftRevision();
        long worldRevision = editorWorlds.worldRevision(runtime);
        long cartographyRevision = workspace == null ? -1 : workspace.document().cartographyRevision();
        var cartography = workspace == null ? null : checkedCartographies.get(workspace.id());
        if (cartography != null && (cartography.definition() != definition.cartography()
                || cartography.stamp().cartographyRevision() != cartographyRevision)) {
            checkedCartographies.remove(workspace.id());
            cartography = null;
        }
        var compilation = workspace == null ? List.<ValidationIssue>of()
            : workspace.compilationIssues(draftRevision, worldRevision);
        var compilationState = workspace == null ? null : workspace.compilationDiagnostics();
        long tick = runtime == null ? 0 : runtime.level().getServer().getTickCount();
        var previous = validationCache.get(administrator);
        if (previous != null && previous.draftRevision() == draftRevision
                && previous.runtime() == runtime && previous.worldRevision() == worldRevision
                && previous.cartography() == cartography
                && previous.definition().equals(definition) && previous.compilationIssues().equals(compilation)
                && java.util.Objects.equals(previous.compilationState(), compilationState)
                && tick - previous.checkedTick() < 200) return previous.report();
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
            if (runtime != null) {
                var worldIssues = new net.methanium.veiled.map.validation.MapWorldValidator().validate(definition, runtime.level()).issues();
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
            for (var ignoredIssue : compilation) sources.add(compilationState == null || compilationState.source() == null
                ? ValidationPass.UNKNOWN : compilationState.source());
            var report = new ValidationReport(issues);
            var evidence = new EditorValidationEvidence(stamp, completed, sources,
                workspace == null ? -1 : workspace.document().positionalGeneration());
            if (administrator != null) validationCache.put(administrator, new CachedValidation(draftRevision, worldRevision, runtime, tick,
                definition, compilation, compilationState, cartography, report, evidence));
            return report;
        }
    }
}
