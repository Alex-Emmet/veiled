package net.methanium.veiled.game.information;

import java.util.UUID;

public record KnowledgeEntry(
    ObservationType type,
    UUID targetPlayer,
    InformationValue value,
    String source,
    int round
) {
    public KnowledgeEntry(ObservationType type, UUID targetPlayer, InformationValue value, String source) {
        this(type, targetPlayer, value, source, 0);
    }

    public KnowledgeEntry(ObservationType type, UUID targetPlayer, String value, String source) {
        this(type, targetPlayer, InformationValue.text(value), source, 0);
    }
}
