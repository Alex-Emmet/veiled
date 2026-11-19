package net.methanium.veiled.game.content.core.abilities.action;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;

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
import net.methanium.veiled.game.mechanics.ability.target.TargetLifeRequirement;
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

public final class InstigatorAttackAbilities {
    private InstigatorAttackAbilities() {}

    public static void registerHitman() {
        AbilityBuilders.requiredNightAction("hitman_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), "hitman_kill",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    public static void registerHunter() {
        AbilityBuilders.requiredNightAction("hunter_guess", TargetRules.hunterRoleGuess(),
            new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            InstigatorAttackAbilities::hunterTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var guess = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                boolean correct = context.registration().resolve(guess.player()).roleId().equals(guess.roleId());
                if (context.session().statuses().hasFlag(context.player(intent.actorId()),
                        net.methanium.veiled.game.mechanics.status.StatusFlag.POISONED)) {
                    correct = context.session().random().chance(0.5);
                }
                if (!correct) return true;
                effects.matchMemory(new MatchMemoryEffect.Increment(CoreMemoryKeys.HUNTER_TROPHIES, 1));
                effects.lethal(new LethalAttempt(intent.actorId(), guess.player(), "hunter_guess",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    public static void registerScythe() {
        AbilityBuilders.requiredNightAction("scythe_anchor", (context, target) ->
                target instanceof AbilityTarget.PlayerDirectionTarget selected
                    && TargetRules.LIVING_PLAYER.valid(context, new AbilityTarget.PlayerTarget(selected.playerId())),
            new TargetSpec(TargetInputKind.PLAYER_DIRECTION, 1, 1, true, false),
            context -> context.actor().role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isEmpty(),
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var selection = (AbilityTarget.PlayerDirectionTarget) intent.target();
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.SCYTHE_ROUTE,
                    new ScytheRoute(selection.playerId(), selection.direction())));
                effects.lethal(new LethalAttempt(intent.actorId(), selection.playerId(), "scythe_attack",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightlyEvent("scythe_step", net.methanium.veiled.game.mechanics.ability.event.EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_ONLY,
            context -> context.actor().role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isPresent()
                && context.session().round() > 0,
            (context, intent, effects) -> {
                var route = context.roleMemory(intent.actorId()).get(CoreMemoryKeys.SCYTHE_ROUTE).orElseThrow();
                var cursor = context.session().player(route.cursor());
                var target = route.direction() == net.methanium.veiled.game.mechanics.ability.target.SeatDirection.CLOCKWISE
                    ? context.session().seats().nextAlive(cursor) : context.session().seats().previousAlive(cursor);
                if (target.id().equals(intent.actorId())) {
                    target = route.direction() == net.methanium.veiled.game.mechanics.ability.target.SeatDirection.CLOCKWISE
                        ? context.session().seats().nextAlive(target) : context.session().seats().previousAlive(target);
                }
                if (target.id().equals(intent.actorId())) return true;
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.SCYTHE_ROUTE,
                    new ScytheRoute(target.id(), route.direction())));
                effects.lethal(new LethalAttempt(intent.actorId(), target.id(), "scythe_attack",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    private static TargetSpec hunterTargetSpec(TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> !player.id().equals(context.actor().id()))
            .filter(player -> player.effectiveTeam() == Team.BAD)
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.hunter_ally"))
            .toList();
        return new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false).withExclusions(exclusions);
    }

    public static void registerFangGu() {
        AbilityBuilders.requiredNightAction("fang_gu_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(TargetLifeRequirement.LIVING, true), AbilityAvailability.NOT_FIRST_NIGHT,
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "fang_gu_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }
}
