package net.methanium.veiled.game.information;

import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

public record KnowledgeEntry(
    ObservationType type,
    InformationSubject subject,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase
) {
    public KnowledgeEntry { java.util.Objects.requireNonNull(subject); }
    public KnowledgeEntry(ObservationType type, UUID targetPlayer, InformationValue value, String source) {
        this(type, InformationSubject.of(targetPlayer), value, source, 0, MatchPhase.STARTING);
    }

    public KnowledgeEntry(ObservationType type, UUID targetPlayer, String value, String source) {
        this(type, InformationSubject.of(targetPlayer), InformationValue.text(value), source, 0, MatchPhase.STARTING);
    }
}
