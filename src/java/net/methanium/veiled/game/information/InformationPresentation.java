package net.methanium.veiled.game.information;

import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.role.RoleArchetype;

public record InformationPresentation(
    InformationValueType valueType,
    SentenceKind kind,
    String sentenceKey,
    DeliveryTiming deliveryTiming,
    boolean usesTargetPlayer,
    RoleArchetype candidateArchetype,
    String sourceLabelTranslationKey
) {
    public InformationPresentation {
        java.util.Objects.requireNonNull(sourceLabelTranslationKey);
    }
    public enum SentenceKind {
        ROLE, CANDIDATE_ROLE, INTEGER, PLAYER_ROLE_PAIRS, ROLE_LIST, BOOLEAN, ROLE_PAIR, PLAYER_PAIR, GRIMOIRE,
        PLAYER, PLAYER_TRIPLE, COUNT_SENTENCE, RECEIVED_INFORMATION, VOTE_AUDIT, PLAYER_LIST, ACTION_NAME, ARCHETYPE, TEAM
    }
}
