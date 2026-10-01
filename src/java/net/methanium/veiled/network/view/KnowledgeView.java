package net.methanium.veiled.network.view;

import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.MatchPhase;

public record KnowledgeView(
    ObservationType type,
    InformationSubject subject,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase
) {
    public KnowledgeView { java.util.Objects.requireNonNull(subject); }
}
