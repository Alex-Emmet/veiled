package net.methanium.veiled.game.content.role.definition;

import java.util.List;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationModifier;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.death.rules.LethalImmunityRule;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.meeting.board.BoardQualificationRule;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationModifier;

public record RoleModifierSpec(List<RoleModifierBinding<VoteModifier>> votes,
        List<RoleModifierBinding<NominationModifier>> nominations,
        List<RoleModifierBinding<BoardQualificationRule>> boardQualification,
        List<RoleModifierBinding<DeathInterceptor>> deathInterceptors,
        List<RoleModifierBinding<RegistrationModifier>> registrations,
        List<RoleModifierBinding<LethalImmunityRule>> immunities,
        List<RoleModifierBinding<LethalReplacementRule>> replacements) {
    public RoleModifierSpec {
        votes = List.copyOf(votes); nominations = List.copyOf(nominations);
        boardQualification = List.copyOf(boardQualification); deathInterceptors = List.copyOf(deathInterceptors);
        registrations = List.copyOf(registrations); immunities = List.copyOf(immunities);
        replacements = List.copyOf(replacements);
    }
    public static RoleModifierSpec none() {
        return new RoleModifierSpec(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
