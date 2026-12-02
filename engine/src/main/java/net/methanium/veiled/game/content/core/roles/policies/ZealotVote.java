package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacement;
import net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule;
import net.methanium.veiled.game.history.life.LethalReplacementRecord;
import net.methanium.veiled.game.history.role.RoleChangeCauseRecord;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public final class ZealotVote {
    private ZealotVote() {}

    public static VoteModifier zealotVote() {
        return lock -> lock.session().players().stream().filter(GamePlayer::alive).count() < 5
            ? VoteModifierSnapshot.identity() : new ZealotVoteSnapshot(lock.voter().id(), lock.voter().role().functionalDefinition().id());
    }
    private record ZealotVoteSnapshot(java.util.UUID owner, String role) implements VoteModifierSnapshot {
        @Override public EffectiveVoteState modify(EffectiveVoteState input, net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluationContext context) {
            return EffectiveVoteState.YES;
        }
        @Override public net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause explainChange(EffectiveVoteState before,
                EffectiveVoteState after, net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluationContext context) {
            return new net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause("forced_yes", owner, role, null);
        }
    }

}
