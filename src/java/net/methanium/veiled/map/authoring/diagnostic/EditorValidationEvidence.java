package net.methanium.veiled.map.authoring.diagnostic;

import java.util.List;
import java.util.Map;

public record EditorValidationEvidence(ValidationStamp current, Map<ValidationPass, ValidationStamp> completed, List<ValidationPass> sources, long positionalGeneration, java.util.UUID reportId, int offset, int total, int errors, int warnings, java.util.Set<Integer> ambiguous) {
    public static final EditorValidationEvidence EMPTY = new EditorValidationEvidence(new ValidationStamp(-1, -1, -1), Map.of(), List.of(), -1, new java.util.UUID(0, 0), 0, 0, 0, 0, java.util.Set.of());
    public EditorValidationEvidence(ValidationStamp current, Map<ValidationPass, ValidationStamp> completed, List<ValidationPass> sources) { this(current, completed, sources, -1, new java.util.UUID(0, 0), 0, sources.size(), 0, 0, java.util.Set.of()); }
    public EditorValidationEvidence(ValidationStamp current, Map<ValidationPass, ValidationStamp> completed, List<ValidationPass> sources, long positionalGeneration) { this(current, completed, sources, positionalGeneration, new java.util.UUID(0, 0), 0, sources.size(), 0, 0, java.util.Set.of()); }
    public EditorValidationEvidence { java.util.Objects.requireNonNull(current); completed = Map.copyOf(completed); sources = List.copyOf(sources); ambiguous = java.util.Set.copyOf(ambiguous); }
}
