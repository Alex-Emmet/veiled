package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.information.InformationValue;

public record KnowledgeView(
    ObservationType type,
    UUID targetPlayer,
    InformationValue value,
    String source,
    int round
) {}
