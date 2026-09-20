package net.methanium.veiled.game.information;

import java.util.UUID;

public record KnowledgeEntry(
    ObservationType type,
    UUID targetPlayer,
    InformationValue value,
    String source
) {
    public KnowledgeEntry(ObservationType type, UUID targetPlayer, String value, String source) {
        this(type, targetPlayer, InformationValue.text(value), source);
    }
}
