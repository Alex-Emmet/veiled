package net.methanium.veiled.game.information;

import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

public record KnowledgeEntry(
    ObservationType type,
    UUID targetPlayer,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase
) {
    public KnowledgeEntry(ObservationType type, UUID targetPlayer, InformationValue value, String source) {
        this(type, targetPlayer, value, source, 0, MatchPhase.STARTING);
    }

    public KnowledgeEntry(ObservationType type, UUID targetPlayer, String value, String source) {
        this(type, targetPlayer, InformationValue.text(value), source, 0, MatchPhase.STARTING);
    }
}
