package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import java.util.Set;
import net.methanium.veiled.game.history.action.AbilitySuppressionRecord;
import net.methanium.veiled.game.history.life.LethalReplacementRecord;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.history.life.RevivalRecord;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.history.meeting.VoteModificationRecord;
import net.methanium.veiled.game.history.outcome.WinSuppressionRecord;
import net.methanium.veiled.presentation.text.GameTerm;

final class CausalFactDescriptions {
    private CausalFactDescriptions() {}

    record Description(StoryThread.Kind kind, String text, Set<GameTerm> terms) {}

    static Description describe(Object value, JournalFormatter format) {
        if (value instanceof RegistrationCheckRecord check) {
            var registered = check.resolution().registeredIdentity();
            String text = format.player(check.actor()) + " checked " + format.player(check.subject()) + " through "
                + EnglishCatalog.abilityName(check.abilityId()) + ". "
                + format.player(check.subject()) + " registered as " + format.role(registered.roleId()) + ", "
                + format.team(registered.team()) + ", for that mechanical check. The actor did not receive this registration as knowledge.";
            return new Description(StoryThread.Kind.MECHANICAL_REGISTRATION, text, Set.of(GameTerm.REGISTRATION, GameTerm.TRUE_IDENTITY));
        }
        if (value instanceof RevivalRecord revival) return new Description(StoryThread.Kind.REVIVAL,
            format.player(revival.source()) + " returned " + format.player(revival.target()) + " to life through "
                + EnglishCatalog.abilityName(revival.abilityId()) + ".",
            Set.of(GameTerm.RETURN_TO_LIFE, GameTerm.ROLE_STATE));
        if (value instanceof RoleChangeCauseRecord change) return new Description(StoryThread.Kind.ROLE_CHANGE,
            format.player(change.source()) + " caused " + format.player(change.player()) + " to change from "
                + format.role(change.previousRole()) + " to " + format.role(change.newRole()) + " through "
                + EnglishCatalog.abilityName(change.sourceAbilityId()) + ".", Set.of(GameTerm.SUCCESSION));
        if (value instanceof AbilitySuppressionRecord suppression) return new Description(StoryThread.Kind.ABILITY_SUPPRESSION,
            format.player(suppression.source()) + " suppressed " + suppression.suppressedAbilityInstances().size()
                + " recorded ability instances belonging to " + format.player(suppression.target()) + " until "
                + suppression.expiry().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + " through "
                + EnglishCatalog.abilityName(suppression.sourceAbilityId()) + ".",
            Set.of(GameTerm.ACTIVE_NIGHT_ABILITY));
        if (value instanceof LethalReplacementRecord replacement) return new Description(StoryThread.Kind.LETHAL_REPLACEMENT,
            format.player(replacement.source()) + "'s " + format.role(replacement.sourceRoleId()) + " attack on "
                + format.player(replacement.originalVictim()) + " had its lethal contribution replaced by "
                + replacement.replacementType().replace('_', ' ') + ".", Set.of(GameTerm.LINEAGE, GameTerm.SUCCESSION));
        if (value instanceof VoteModificationRecord vote) return new Description(StoryThread.Kind.VOTE_QUALIFICATION,
            format.player(vote.voter()) + "'s " + vote.modifierId().replace('_', ' ') + " modifier changed the vote from "
                + vote.input() + " to " + vote.output() + ".", Set.of(GameTerm.BASE_VOTE, GameTerm.EFFECTIVE_VOTE));
        if (value instanceof WinSuppressionRecord suppression) return new Description(StoryThread.Kind.WIN_SUPPRESSION,
            format.player(suppression.source()) + " " + (suppression.state() == WinSuppressionRecord.State.ACTIVATED ? "activated" : "cleared")
                + " the " + suppression.suppressionId().replace('_', ' ') + " victory suppression"
                + (suppression.executionBatchId() == null ? "." : " linked to execution death batch " + suppression.executionBatchId() + "."),
            Set.of(GameTerm.EXECUTION));
        return null;
    }
}
