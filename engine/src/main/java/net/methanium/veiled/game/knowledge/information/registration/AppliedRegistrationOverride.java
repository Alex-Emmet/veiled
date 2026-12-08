package net.methanium.veiled.game.knowledge.information.registration;

import java.util.UUID;
import net.methanium.veiled.game.history.semantics.RuleCommitmentFact;

public record AppliedRegistrationOverride(UUID source, UUID subject, String sourceAbility,
        RegistrationIdentity identity, RegistrationPurpose purpose, int fromRound, int throughRound,
        int precedence, Integer ownerRoleGeneration) implements RuleCommitmentFact {}
