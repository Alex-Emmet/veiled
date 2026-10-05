package net.methanium.veiled.game.information;

import java.util.UUID;
import java.util.List;
import net.methanium.veiled.game.MatchPhase;

public record KnowledgeEntry(
    ObservationType type,
    InformationSubject subject,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase,
    List<InformationValue> plausibleValues
) {
    public KnowledgeEntry {
        java.util.Objects.requireNonNull(subject);
        plausibleValues = List.copyOf(plausibleValues);
    }
    public KnowledgeEntry(ObservationType type, InformationSubject subject, InformationValue value,
            String source, int round, MatchPhase phase) {
        this(type, subject, value, source, round, phase, List.of(value));
    }
    public KnowledgeEntry(ObservationType type, UUID targetPlayer, InformationValue value, String source) {
        this(type, InformationSubject.of(targetPlayer), value, source, 0, MatchPhase.STARTING);
    }

    public KnowledgeEntry(ObservationType type, UUID targetPlayer, String value, String source) {
        this(type, InformationSubject.of(targetPlayer), InformationValue.text(value), source, 0, MatchPhase.STARTING);
    }
}
