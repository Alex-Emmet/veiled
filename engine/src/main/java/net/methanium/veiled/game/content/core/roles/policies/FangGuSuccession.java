package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;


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

public final class FangGuSuccession {
    private FangGuSuccession() {}

    public static LethalReplacementRule fangGuJump() {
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
    }}
