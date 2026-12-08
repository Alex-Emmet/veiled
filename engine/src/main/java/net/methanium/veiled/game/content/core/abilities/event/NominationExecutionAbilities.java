package net.methanium.veiled.game.content.core.abilities.event;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;

import net.methanium.veiled.game.content.core.abilities.action.InstigatorAttackAbilities;

import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.DemagogueProgress;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;
import net.methanium.veiled.game.content.core.roles.state.ScytheRoute;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetExclusion;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PlayerNoticeEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;

public final class NominationExecutionAbilities {
    private NominationExecutionAbilities() {}

    public static void registerHeretic() {
        AbilityBuilders.dayAction("heretic_name_role", (context, target) -> target instanceof AbilityTarget.RoleTarget role
                && context.session().publicReachableRoleIds().contains(role.roleId())
                && context.session().content().role(role.roleId()).team() != net.methanium.veiled.game.content.role.definition.Team.BAD,
            new TargetSpec(TargetInputKind.ROLE, 0, 0, false, false), AbilityAvailability.ALWAYS,
            1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC, (context, intent, effects) -> {
                effects.executionRegistrationWin(new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionRegistrationWinCommitment(
                    ((AbilityTarget.RoleTarget) intent.target()).roleId(),
                    net.methanium.veiled.game.content.role.definition.Team.BAD,
                    net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
                    "heretic_execution", "win.veiled.heretic_execution",
                    net.methanium.veiled.game.mechanics.effect.CommittedEffectExpiry.OWNER_DEATH, context.ownerLife()));
                effects.publicNotice(new net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect(
                    "splash.veiled.heretic.title", "splash.veiled.heretic.subtitle",
                    "role.veiled." + ((AbilityTarget.RoleTarget) intent.target()).roleId() + ".name"));
                return true;
            });
    }

    private static void registerProsecutorInfo() {
        AbilityBuilders.startInfo("prosecutor_target", (context, intent, effects) -> {
            UUID target = context.session().memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElseThrow();
            effects.observe(prosecutorObservation(intent.actorId(), target));
            return true;
        });
    }

    public static net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest prosecutorObservation(UUID owner, UUID target) {
        return net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.fixed(owner,
            net.methanium.veiled.game.knowledge.information.value.InformationSubject.none(),
            net.methanium.veiled.game.knowledge.information.delivery.ObservationType.CUSTOM,
            net.methanium.veiled.game.knowledge.information.value.InformationValue.player(target),
            net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy.ALIVE_ONLY);
    }

    public static void registerProsecutor() {
        registerProsecutorInfo();
        AbilityBuilders.eventTrigger("prosecutor_bind_nomination", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).filter(nomination.nominee()::equals).isPresent(),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                var nomination = (net.methanium.veiled.game.mechanics.event.GameEvent.PlayerNominated) context.event();
                effects.executionWin(new net.methanium.veiled.game.mechanics.action.effect.life.ExecutionWinCommitment(
                    nomination.nominee(), nomination.nominationId(), Integer.MAX_VALUE,
                    net.methanium.veiled.game.content.role.definition.Team.BAD, net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
                    "prosecutor_execution", "win.veiled.prosecutor_execution"));
                return true;
            });
    }

    public static void registerHitmanProgress() {
        AbilityBuilders.eventTrigger(
            "hitman_progress",
            AbilityTrigger.ON_DEATH_BATCH,
            EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD,
            -1,
            UseResetPolicy.NEVER,
            DysfunctionPolicy.UNAFFECTED,
            (context, intent, effects) -> {
                var batch = (GameEvent.DeathsFinalized) context.event();

                var contract = context.session().memory()
                    .get(CoreMemoryKeys.HITMAN_CONTRACT)
                    .orElse(null);
                if (contract == null) return true;

                Set<String> completed = new LinkedHashSet<>(contract.completedRoleIds());

                for (var death : batch.deaths()) {
                    if (death.victimRole() == null) continue;

                    String roleId = death.victimRole().roleId();
                    if (contract.targetRoleIds().contains(roleId)) {
                        completed.add(roleId);
                    }
                }

                if (completed.equals(contract.completedRoleIds())) {
                    return true;
                }

                effects.matchMemory(new MatchMemoryEffect.Merge<>(
                    CoreMemoryKeys.HITMAN_CONTRACT,
                    new HitmanContract(contract.targetRoleIds(), completed),
                    HitmanContract::mergeProgress
                ));

                if (context.session().matchParameters().roleRules()
                        .get(CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS)) {
                    context.session().players().stream()
                        .filter(GamePlayer::alive)
                        .filter(player -> player.role().definition()
                            .id().equals("hitman"))
                        .findFirst()
                        .ifPresent(player -> effects.notice(
                            new PlayerNoticeEffect(
                                player.id(),
                                "feedback.veiled.hitman.progress"
                            )
                        ));
                }

                return true;
            }
        );
    }

    public static void registerMartyr() {
        AbilityBuilders.eventTrigger("martyr_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted executed
                && executed.player().equals(owner.id())
                && executed.execution().round() >= session.matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.MARTYR_START_DAY),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_OR_DEAD, 1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, true));
                return true;
            });
    }

    public static void registerDemagogue() {
        AbilityBuilders.eventTrigger("demagogue_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> {
                if (!(event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted executed)
                        || executed.execution().nominationId() == null) return false;
                return session.ledger().nomination(executed.execution().nominationId())
                    .map(nomination -> nomination.nominator().equals(owner.id())).orElse(false);
            }, net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                var executed = (net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted) context.event();
                var owner = context.session().player(intent.actorId());
                var progress = owner.role().memory().getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS,
                    DemagogueProgress.empty());
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.DEMAGOGUE_PROGRESS, progress.with(executed.player())));
                return true;
            });
    }
}
