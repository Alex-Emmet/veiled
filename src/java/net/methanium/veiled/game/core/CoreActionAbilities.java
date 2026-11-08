package net.methanium.veiled.game.core;

import static net.methanium.veiled.game.core.CoreInformationAbilities.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityAvailabilityRule;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetRule;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.ReviveEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

final class CoreActionAbilities {
    private static final AbilityAvailabilityRule MOONCHILD_PENDING = context ->
        context.actor().role().memory().get(CoreMemoryKeys.MOONCHILD_PENDING_TARGET).isPresent();

    private CoreActionAbilities() {}

    static void nightlyEvents() {
        AbilityBuilders.nightlyEvent("hydra_resolve", EventRules.ANY, ResolutionStep.PROTECTION_AND_LETHAL,
            OwnerLifePolicy.ALIVE_OR_DEAD, context -> context.session().round() > 0
                && HydraRules.isActiveHolder(context.session(), context.actor().id())
                && context.session().collectiveNightActions().lockedHydra()
                    .filter(decision -> decision.round() == context.session().round()
                        && decision.hydra().equals(context.actor().id())).isPresent(),
            (context, intent, effects) -> {
                var decision = context.ability().memory().get(CoreMemoryKeys.HYDRA_LOCKED_DECISION)
                    .or(() -> context.session().collectiveNightActions().lockedHydra()).orElseThrow();
                for (UUID target : decision.hydraSelection().stream().sorted().toList()) {
                    effects.explicitTarget(target);
                    if (decision.unanimous()) {
                        effects.lethal(new LethalAttempt(intent.actorId(), target, "hydra_resolve",
                            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    } else {
                        effects.status(new StatusApplication(intent.actorId(), target, CoreStatuses.POISONED, 1));
                    }
                }
                return true;
            });
        AbilityBuilders.nightlyEvent("moonchild_resolve", EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, OwnerLifePolicy.DEAD_ONLY, MOONCHILD_PENDING,
            (context, intent, effects) -> {
                var owner = context.player(intent.actorId());
                UUID target = owner.role().memory()
                    .get(CoreMemoryKeys.MOONCHILD_PENDING_TARGET).orElse(null);
                if (target == null) return false;
                effects.roleMemory(new RoleMemoryEffect.Remove(owner.id(), CoreMemoryKeys.MOONCHILD_PENDING_TARGET));
                var victim = context.session().findPlayer(target);
                if (victim != null && victim.alive()) {
                    effects.lethal(new LethalAttempt(owner.id(), target, "moonchild_resolve",
                        AttackKind.SPECIAL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.nightlyEvent("shabaloth_revival", EventRules.ANY, ResolutionStep.POST_LETHAL,
            OwnerLifePolicy.ALIVE_ONLY, AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
                var owner = context.player(intent.actorId());
                var eligible = context.session().ledger().deaths().stream()
                    .filter(death -> death.round() < context.session().round())
                    .filter(death -> !context.session().player(death.victim()).alive())
                    .filter(death -> context.session().ledger().latestDeath(death.victim())
                        .filter(current -> current == death).isPresent())
                    .filter(death -> death.sources().stream().anyMatch(source -> owner.id().equals(source.actor())
                        && "shabaloth_kill".equals(source.abilityId())))
                    .map(death -> death.victim()).distinct().toList();
                if (!eligible.isEmpty() && context.session().random().chance(CoreRoleParameters.SHABALOTH_REVIVE.asDouble())) {
                    effects.revive(new ReviveEffect(owner.id(), context.session().random().choose(eligible)));
                }
                return true;
            });
    }

    static void dayActions() {
        AbilityBuilders.dayAction("slayer_shot", ActionWindow.OPEN_DAY,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(target).archetype() == RoleArchetype.INSTIGATOR) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "slayer_shot", AttackKind.SPECIAL, LethalPolicy.UNSTOPPABLE));
                }
                return true;
            });
        AbilityBuilders.dayAction("juggler_guesses", TargetRules.guessList(1, 5),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.GUESS_LIST, 1, 5, false, false),
            AbilityAvailability.FIRST_DAY_ONLY, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var guesses = ((AbilityTarget.GuessListTarget) intent.target()).guesses();
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.JUGGLER_GUESSES, guesses));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.JUGGLER_RESULT_UNRELIABLE, context.unreliableInformation()));
                return true;
            });
    }

    static void nightActions() {
        AbilityBuilders.requiredNightAction("advocate_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.status(new StatusApplication(intent.actorId(), target, CoreStatuses.ADVOCATE_PROTECTION, 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("agitator_choose", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.status(new StatusApplication(intent.actorId(), target, CoreStatuses.AGITATOR_MARK, 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("fortune_teller_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.information().withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID redHerring = context.player(intent.actorId()).role().memory()
                    .getOrDefault(CoreMemoryKeys.FORTUNE_RED_HERRING, null);
                boolean instigator = targets.stream().anyMatch(target ->
                    context.registration().resolve(target).archetype() == RoleArchetype.INSTIGATOR
                    || target.equals(redHerring));
                var request = net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(),
                    new net.methanium.veiled.game.information.InformationSubject.None(), ObservationType.BOOLEAN_RESULT,
                    InformationValue.yesNo(instigator), InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.information.PublicBooleanDomains.fortuneTeller(intent.actorId(), targets));
                effects.observe(request);
                return true;
            });
        AbilityBuilders.requiredNightAction("monk_protect", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            net.methanium.veiled.game.ability.TargetSpecResolver.excludingThirdConsecutiveSelection(TargetSpec.player(true, false)),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.protect(new ProtectionEffect(intent.actorId(), target, "monk_protect",
                    net.methanium.veiled.game.death.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
                return true;
            });
        AbilityBuilders.requiredNightAction("gambler_guess", TargetRules.playerRoleGuess(false),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.NO_EFFECT,
            (context, intent, effects) -> {
                var guess = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                if (!context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) {
                    effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "gambler_guess", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.requiredNightAction("butler_pick_master", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.BUTLER_MASTER,
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId()));
                return true;
            });
        AbilityBuilders.requiredNightAction("poisoner_poison", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, effects) -> {
                effects.status(new StatusApplication(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    CoreStatuses.POISONED, 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("godfather_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().round() > 0 && context.session().ledger().deathsToday(context.session().round()).stream()
                .anyMatch(death -> death.victimRole() != null && death.victimRole().archetype() == RoleArchetype.BURDENER),
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "godfather_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightAction("assassin_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "assassin_kill", AttackKind.SPECIAL, LethalPolicy.UNSTOPPABLE));
                return true;
            });
        AbilityBuilders.requiredNightAction("witch_curse", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().players().stream().filter(GamePlayer::alive).count() > 3,
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, effects) -> {
                effects.status(new StatusApplication(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    CoreStatuses.WITCH_CURSE, 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("vote_curse", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.status(new StatusApplication(intent.actorId(), target, CoreStatuses.VOTE_CURSE, 1));
                return true;
            });
        AbilityBuilders.requiredNightAction("imp_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.requiredNightAction("shabaloth_kill", TargetRules.exactlyLivingPlayers(2, true),
            TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.NO_EFFECT,
            (context, intent, effects) -> {
                for (UUID target : ((AbilityTarget.PlayerListTarget) intent.target()).players()) {
                    if (!context.session().player(target).alive()) continue;
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        TargetRule poTargets = (context, target) -> {
            if (!(target instanceof AbilityTarget.PlayerListTarget list)) return false;
            boolean charged = isPoChargedForRound(context.ability(), context.session().round());
            if (!charged && list.players().isEmpty()) return true;
            int count = charged ? 3 : 1;
            return list.players().size() == count && TargetRules.exactlyLivingPlayers(count, true).valid(context, target);
        };
        AbilityBuilders.requiredNightAction("po_kill", poTargets,
            TargetSpec.playerList(0, 1, true, true),
            context -> isPoChargedForRound(context.ability(), context.session().round())
                ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            (context, intent, effects) -> {
                var ability = context.ability();
                boolean charged = isPoChargedForRound(context.ability(), context.selectedRound());
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (!charged && targets.isEmpty()) {
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Set<>(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND, context.session().round()));
                } else if (charged) {
                    for (UUID target : targets) {
                        if (!context.session().player(target).alive()) continue;
                        effects.lethal(new LethalAttempt(intent.actorId(), target, "po_kill",
                            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    }
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND));
                } else {
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND));
                    if (context.session().player(targets.getFirst()).alive()) {
                        effects.lethal(new LethalAttempt(intent.actorId(), targets.getFirst(), "po_kill",
                            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    }
                }
                return true;
            });
        AbilityBuilders.requiredNightAction("greater_imp_kill", TargetRules.exactlyLivingPlayers(2, true),
            TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.deferred(ResolutionStep.PROTECTION_AND_LETHAL).withTargetValidation(
                net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.NO_EFFECT,
            (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (targets.contains(intent.actorId())) {
                    effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "greater_imp_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                } else for (UUID target : targets) {
                    if (!context.session().player(target).alive()) continue;
                    effects.lethal(new LethalAttempt(intent.actorId(), target,
                        "greater_imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.requiredNightAction("dreamer_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.information().withTargetValidation(net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String actual = context.registration().resolve(target).roleId();
                List<String> good = context.session().possibleRoleIds().stream().sorted()
                    .map(context.session().content()::role)
                    .filter(role -> role.team() == Team.GOOD).map(role -> role.id()).filter(role -> !role.equals(actual)).toList();
                List<String> bad = context.session().possibleRoleIds().stream().sorted()
                    .map(context.session().content()::role)
                    .filter(role -> role.team() == Team.BAD).map(role -> role.id()).filter(role -> !role.equals(actual)).toList();
                List<String> pair = new ArrayList<>();
                if (context.registration().resolve(target).team() == Team.GOOD) {
                    pair.add(actual); pair.add(bad.isEmpty() ? actual : context.session().random().choose(bad));
                } else {
                    pair.add(good.isEmpty() ? actual : context.session().random().choose(good)); pair.add(actual);
                }
                observe(effects, intent.actorId(), target, ObservationType.CUSTOM, InformationValue.roles(pair),
                    InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.information.PublicInformationDomains.dreamerPair(intent.actorId(), target));
                return true;
            });
    }

    static boolean isPoChargedForRound(net.methanium.veiled.game.ability.AbilityInstance ability, int round) {
        Integer chargeRound = ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElse(null);
        return chargeRound != null && round == chargeRound + 1;
    }

}
