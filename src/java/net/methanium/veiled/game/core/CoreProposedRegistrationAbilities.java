package net.methanium.veiled.game.core;

import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.information.registration.*;
import net.methanium.veiled.game.role.Team;

final class CoreProposedRegistrationAbilities {
    private CoreProposedRegistrationAbilities() {}

    static void initialize() {
        AbilityBuilders.requiredNightAction("forger_choose", (context, target) ->
                target instanceof AbilityTarget.PlayerRoleGuessTarget selected
                    && TargetRules.OTHER_LIVING_PLAYER.valid(context, new AbilityTarget.PlayerTarget(selected.player()))
                    && context.session().possibleRoleIds().contains(selected.roleId())
                    && context.session().content().role(selected.roleId()).team() == Team.GOOD,
            new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            context -> new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false).withAllowedRoles(
                context.session().possibleRoleIds().stream().filter(id -> context.session().content().role(id).team() == Team.GOOD)
                    .collect(java.util.stream.Collectors.toSet())),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, out) -> {
                var choice = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                var role = context.session().content().role(choice.roleId());
                out.causalFact(new AppliedRegistrationOverride(intent.actorId(), choice.player(), "forger_choose",
                    new RegistrationIdentity(role.id(), role.team(), role.archetype()), RegistrationPurpose.INFORMATION,
                    context.session().round(), context.session().round(), 100, null));
                return true;
            });
        AbilityBuilders.requiredNightAction("mimic_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "mimic_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("mimic_disguise", AbilityTrigger.ON_DEATH_BATCH, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, out) -> {
                if (!(context.event() instanceof GameEvent.DeathsFinalized batch)) return false;
                var death = batch.deaths().stream().filter(record -> record.victimRole() != null)
                    .filter(record -> record.sources().stream().anyMatch(source -> source.actor().equals(intent.actorId())
                        && source.abilityId().equals("mimic_kill")))
                    .min(java.util.Comparator.comparingInt(record -> context.session().player(record.victim()).seatIndex()));
                if (death.isEmpty()) return true;
                var identity = death.get().victimRole();
                out.causalFact(new AppliedRegistrationOverride(intent.actorId(), intent.actorId(), "mimic_disguise",
                    new RegistrationIdentity(identity.roleId(), identity.team(), identity.archetype()), RegistrationPurpose.INFORMATION,
                    context.session().round(), Integer.MAX_VALUE, 50, context.player(intent.actorId()).roleGeneration()));
                return true;
            });
    }
}
