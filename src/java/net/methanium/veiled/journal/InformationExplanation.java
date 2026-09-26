package net.methanium.veiled.journal;

import java.util.UUID;
import net.methanium.veiled.game.information.InformationProvenance;
import net.methanium.veiled.game.information.InformationValue;

public record InformationExplanation(long factId, UUID recipient, String sourceAbilityId,
        InformationValue mechanicalValue, InformationValue deliveredValue, boolean unreliable,
        InformationProvenance provenance, String knowledgeBoundary) {}
