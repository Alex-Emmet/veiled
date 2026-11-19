package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;

public final class KnowledgeBoundaryRenderer {
    public String describe(InformationValue value) {
        return switch (value.type()) {
            case ROLES -> "The recipient learned the role names only; no player identities were revealed.";
            case CANDIDATE_ROLE -> value.candidateRole().noMatchingRegistration()
                ? "The recipient learned only the reported absence result."
                : "The recipient learned the candidate set and role, but not which candidate matched or the candidate's actual role.";
            case PLAYER_ROLE_PAIRS -> "The recipient learned the listed player-to-role pairings.";
            case PLAYER -> "The recipient learned the identified player.";
            case PLAYERS -> "The recipient learned the listed players.";
            case ROLE -> "The recipient learned the role name only.";
            case GRIMOIRE -> "The recipient received the recorded Grimoire information.";
            default -> "The recipient learned only the displayed result.";
        };
    }
}
