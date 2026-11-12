package net.methanium.veiled.game.core;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.death.LethalReplacement;
import net.methanium.veiled.game.death.LethalReplacementRule;
import net.methanium.veiled.game.history.LethalReplacementRecord;
import net.methanium.veiled.game.history.RoleChangeCauseRecord;
import net.methanium.veiled.game.meeting.EffectiveVoteState;
import net.methanium.veiled.game.meeting.VoteModifier;
import net.methanium.veiled.game.meeting.VoteModifierSnapshot;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.StandardWinRules;
import net.methanium.veiled.game.win.WinPriority;
import net.methanium.veiled.game.win.WinRecipient;
import net.methanium.veiled.game.win.WinSuppressionRule;

final class CoreExpandedRoleRules {
    private CoreExpandedRoleRules() {}

    static final RoleWinRule MASTERMIND_WIN = new RoleWinRule("mastermind_execution", "win.veiled.mastermind.execution",
        WinPriority.ROLE_OVERRIDE, WinRecipient.BAD,
        context -> context.owner().role().memory().getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false));
    static final WinSuppressionRule MASTERMIND_HOLD = new WinSuppressionRule("mastermind_hold",
        Set.of(StandardWinRules.GOOD_NO_INSTIGATOR_ID), context -> context.owner().role().memory()
            .get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND)
            .map(round -> context.session().round() <= round + 1).orElse(false));

    static VoteModifier zealotVote() {
        return lock -> lock.session().players().stream().filter(GamePlayer::alive).count() < 5
            ? VoteModifierSnapshot.identity() : new ZealotVoteSnapshot(lock.voter().id(), lock.voter().role().functionalDefinition().id());
    }
    private record ZealotVoteSnapshot(java.util.UUID owner, String role) implements VoteModifierSnapshot {
        @Override public EffectiveVoteState modify(EffectiveVoteState input, net.methanium.veiled.game.meeting.VoteEvaluationContext context) {
            return EffectiveVoteState.YES;
        }
        @Override public net.methanium.veiled.game.meeting.VoteChangeCause explainChange(EffectiveVoteState before,
                EffectiveVoteState after, net.methanium.veiled.game.meeting.VoteEvaluationContext context) {
            return new net.methanium.veiled.game.meeting.VoteChangeCause("forced_yes", owner, role, null);
        }
    }

    static LethalReplacementRule fangGuJump() {
        return (context, request) -> {
            var attack = request.attempts().stream()
                .filter(attempt -> attempt.source().equals(context.owner().id()) && attempt.abilityId().equals("fang_gu_kill"))
                .filter(attempt -> attempt.sourceRole() != null && attempt.sourceRole().roleId().equals("fang_gu"))
                .findFirst();
            if (attack.isEmpty() || context.role().memory().getOrDefault(CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, false))
                return LethalReplacement.unchanged(request);
            var victim = context.session().player(request.victim());
            if (victim.role().definition().archetype() != RoleArchetype.BURDENER) return LethalReplacement.unchanged(request);
            var source = context.owner().id();
            var remaining = request.attempts().stream().filter(attempt -> !attempt.equals(attack.get())).toList();
            DeathRequest remainder = remaining.isEmpty() ? null : new DeathRequest(request.victim(), request.cause(),
                remaining.stream().map(attempt -> new DeathSource(attempt.source(), attempt.abilityId(), attempt.attackKind(),
                    attempt.sourceRole().team(), attempt.sourceRole().archetype())).toList(),
                remaining.stream().allMatch(attempt -> attempt.policy().replaceable()), remaining);
            var succession = new DeathRequest(source, DeathCause.ABILITY,
                List.of(new DeathSource(source, "fang_gu_succession", AttackKind.SPECIAL,
                    attack.get().sourceRole().team(), attack.get().sourceRole().archetype())), false);
            var replacementFact = new LethalReplacementRecord(
                context.session().round(), source, "fang_gu", "fang_gu_kill", victim.id(), "fang_gu_succession");
            var ability = context.owner().abilities().stream().filter(instance -> instance.definition().id().equals("fang_gu_kill"))
                .findFirst().orElse(null);
            var roleChangeFact = new RoleChangeCauseRecord(
                context.session().round(), context.session().currentTick(), victim.id(), source, ability == null ? null : ability.instanceId(),
                "fang_gu_kill", victim.role().definition().id(), "fang_gu");
            return new LethalReplacement(remainder, List.of(new RoleTransformEffect(source, victim.id(), "fang_gu")),
                List.of(new RoleMemoryEffect.Set<>(source, CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, true),
                    new RoleMemoryEffect.Set<>(victim.id(), CoreMemoryKeys.FANG_GU_LINEAGE_SPENT, true)),
                List.of(), List.of(replacementFact, roleChangeFact), List.of(succession));
        };
    }
}
