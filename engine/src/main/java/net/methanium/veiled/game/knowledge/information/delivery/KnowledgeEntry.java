package net.methanium.veiled.game.knowledge.information.delivery;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.List;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;
import net.methanium.veiled.game.session.state.MatchPhase;

public record KnowledgeEntry(
    ObservationType type,
    InformationSubject subject,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase,
    InformationCandidateSet candidates
) {
    public KnowledgeEntry {
        java.util.Objects.requireNonNull(subject);
        java.util.Objects.requireNonNull(candidates);
    }
    public KnowledgeEntry(ObservationType type, InformationSubject subject, InformationValue value,
            String source, int round, MatchPhase phase, List<InformationValue> plausibleValues) {
        this(type, subject, value, source, round, phase, new InformationCandidateSet(plausibleValues));
    }

    public List<InformationValue> plausibleValues() {
        return candidates.asList();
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
