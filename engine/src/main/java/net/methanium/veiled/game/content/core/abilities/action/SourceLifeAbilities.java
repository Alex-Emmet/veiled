package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;


import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.content.core.*;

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

public final class SourceLifeAbilities {
    private SourceLifeAbilities() {}

    public static void registerPlaguebearer() {
        AbilityBuilders.requiredNightAction("plaguebearer_infect", (context, target) -> {
                    if (!TargetRules.LIVING_PLAYER.valid(context, target)) return false;
                    if (!(target instanceof AbilityTarget.PlayerTarget selected)) return false;
                    var player = context.session().player(selected.playerId());
                    return !PlagueInfection.infectedBy(context.session(), player, context.actor().id());
                },
            TargetSpec.player(true, false), SourceLifeAbilities::plaguebearerTargetSpec,
            PlagueSchedule::infectionNight, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var target = context.session().player(((AbilityTarget.PlayerTarget) intent.target()).playerId());
                PlagueInfection.apply(effects, intent.actorId(), target, context.ownerLife(), context.player(intent.actorId()));
                return true;
            });
    }

    public static void registerTurncoat() {
        AbilityBuilders.requiredNightAction("turncoat_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.publicPlayer(true, false),
            context -> context.actor().role().memory().get(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND)
                .filter(triggerRound -> context.session().round() == triggerRound).isPresent(),
            1, UseResetPolicy.NEVER,
            ActionPolicy.deferred(ResolutionStep.CONTROL)
                .withPendingDeathPolicy(net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy.CANCEL_ON_DEATH), DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                UUID chosen = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (!context.ownerLife().sameLivingLife(context.player(intent.actorId()))) return true;
                boolean qualified = context.session().player(chosen).effectiveTeam() == Team.GOOD;
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_OWNER_LIFE,
                    context.ownerLife()));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED,
                    qualified));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TARGET,
                    chosen));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_SELECTED_TICK,
                    context.session().currentTick()));
                return true;
            });
        AbilityBuilders.eventTrigger("turncoat_arm", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted executed
                && !executed.player().equals(owner.id()) && executed.executedRole().team()
                    == net.methanium.veiled.game.content.role.definition.Team.BAD
                && owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND).isEmpty(),
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY, 1, UseResetPolicy.NEVER,
            DysfunctionPolicy.UNAFFECTED, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND,
                    context.session().round()));
                return true;
            });
        AbilityBuilders.eventTrigger("turncoat_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> {
                if (!(event instanceof net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted executed)) return false;
                UUID target = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET).orElse(null);
                Long selectedAt = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_SELECTED_TICK).orElse(null);
                return owner.role().memory().get(CoreMemoryKeys.TURNCOAT_OWNER_LIFE)
                    .filter(life -> life.sameLivingLife(owner)).isPresent()
                    && target != null && selectedAt != null && target.equals(executed.player())
                    && owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED).orElse(false)
                    && executed.execution().tick() > selectedAt
                    && !session.ledger().diedAfter(owner.id(), selectedAt);
            }, net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY, 1,
            UseResetPolicy.NEVER, net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.UNAFFECTED,
            (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED, true));
                return true;
            });
    }

    public static void registerPlagueSpread() {
        AbilityBuilders.eventTrigger("plaguebearer_spread", AbilityTrigger.ON_EVENING,
            net.methanium.veiled.game.mechanics.ability.event.EventRules.ANY, net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY,
            -1, UseResetPolicy.NEVER, DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                var owner = context.session().player(intent.actorId());
                if (!owner.alive()) return true;
                var sourceLife = net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(owner);
                // Snapshot: a player infected during this evening does not become a new spread source.
                var spreaders = context.session().players().stream()
                    .filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
                    .filter(player -> PlagueInfection.infectedBy(context.session(), player, owner.id()))
                    .toList();
                Set<UUID> spreadTargets = new LinkedHashSet<>();
                for (var spreader : spreaders) spreadNeighbors(context, spreader).stream()
                    .filter(net.methanium.veiled.game.participant.player.GamePlayer::alive)
                    .filter(target -> !PlagueInfection.infectedBy(context.session(), target, owner.id()))
                    .map(net.methanium.veiled.game.participant.player.GamePlayer::id).forEach(spreadTargets::add);
                for (UUID targetId : spreadTargets)
                    PlagueInfection.apply(effects, owner.id(), context.session().player(targetId), sourceLife, owner);
                return true;
            });
    }

    private static TargetSpec devourerTargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> context.session().statuses()
                .find(player, CoreStatuses.DEVOURED, context.actor().id()).isPresent())
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.already_devoured"))
            .toList();
        return TargetSpec.player(true, false).withExclusions(exclusions);
    }

    private static TargetSpec plaguebearerTargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> PlagueInfection.infectedBy(context.session(), player, context.actor().id()))
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.already_plague_infected"))
            .toList();
        return TargetSpec.player(true, false).withExclusions(exclusions);
    }

    public static void registerDevourer() {
        AbilityBuilders.requiredNightAction("devourer_devour", (context, target) ->
                TargetRules.LIVING_PLAYER.valid(context, target)
                    && sessionCanDevour(context.session(), context.actor().id(), target),
            TargetSpec.player(true, false), SourceLifeAbilities::devourerTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ActionPolicy.deferred(ResolutionStep.INFORMATION_MODIFIERS)
                .withPendingDeathPolicy(net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy.CANCEL_ON_DEATH),
            (context, intent, effects) -> {
                if (!context.ownerLife().sameLivingLife(context.player(intent.actorId()))) return true;
                effects.status(new StatusApplication(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), CoreStatuses.DEVOURED, 0,
                    new net.methanium.veiled.game.mechanics.status.StatusLifetime.SourceDeath()));
                return true;
            });
    }

    private static List<net.methanium.veiled.game.participant.player.GamePlayer> spreadNeighbors(
            net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext context,
            net.methanium.veiled.game.participant.player.GamePlayer spreader) {
        boolean both = context.session().matchParameters().roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS);
        if (both) return List.of(context.session().seats().nextAlive(spreader),
            context.session().seats().previousAlive(spreader)).stream().distinct().toList();
        boolean clockwise = context.session().random(net.methanium.veiled.game.session.random.RandomDomain.NIGHT_RESOLUTION).chance(0.5);
        return List.of(clockwise ? context.session().seats().nextAlive(spreader)
            : context.session().seats().previousAlive(spreader));
    }

    private static boolean sessionCanDevour(net.methanium.veiled.game.session.state.GameSession session, UUID owner,
            AbilityTarget target) {
        if (!(target instanceof AbilityTarget.PlayerTarget selected)) return false;
        return session.statuses().find(session.player(selected.playerId()), CoreStatuses.DEVOURED, owner).isEmpty();
    }
}
