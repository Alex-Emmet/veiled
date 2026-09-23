package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.MatchPhase;

public record KnowledgeView(
    ObservationType type,
    UUID targetPlayer,
    InformationValue value,
    String source,
    int round,
    MatchPhase phase
) {}
