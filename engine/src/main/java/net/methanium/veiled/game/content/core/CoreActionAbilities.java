package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.core.roles.policies.HydraRules;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import net.methanium.veiled.game.content.core.abilities.event.ShabalothRevival;

import net.methanium.veiled.game.content.core.abilities.information.JugglerInformation;

import static net.methanium.veiled.game.content.core.CoreInformationAbilities.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityRule;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInputSpec;
import net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect;
import net.methanium.veiled.game.mechanics.action.effect.life.ReviveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.knowledge.information.domain.InformationDomains;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;

final class CoreActionAbilities {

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
        ShabalothRevival.register();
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
        JugglerInformation.registerGuesses();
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
            net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect.singlePlayerStatus(CoreStatuses.AGITATOR_MARK, 1));
        AbilityBuilders.requiredNightAction("fortune_teller_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.information().withTargetValidation(
                net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID redHerring = context.player(intent.actorId()).role().memory()
                    .getOrDefault(CoreMemoryKeys.FORTUNE_RED_HERRING, null);
                boolean instigator = targets.stream().anyMatch(target ->
                    context.registration().resolve(target).archetype() == RoleArchetype.INSTIGATOR
                    || target.equals(redHerring));
                var request = net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest.modifiable(intent.actorId(),
                    new net.methanium.veiled.game.knowledge.information.value.InformationSubject.None(), ObservationType.BOOLEAN_RESULT,
                    InformationValue.yesNo(instigator), InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.knowledge.information.domain.PublicBooleanDomains.fortuneTeller(intent.actorId(), targets));
                effects.observe(request);
                return true;
            });
        AbilityBuilders.requiredNightAction("monk_protect", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver.excludingThirdConsecutiveSelection(TargetSpec.player(true, false)),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.protect(new ProtectionEffect(intent.actorId(), target, "monk_protect",
                    net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope.INSTIGATOR_NIGHT_KILL));
                return true;
            });
        AbilityBuilders.requiredNightAction("gambler_guess", TargetRules.playerRoleGuess(false),
            new TargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.lockedDeferred(ResolutionStep.PROTECTION_AND_LETHAL),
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
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.BUTLER_MASTER_DAY, context.session().round() + 1));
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
            net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect.singlePlayerStatus(CoreStatuses.VOTE_CURSE, 1));
        AbilityBuilders.standardNightLethal("imp_kill");
        AbilityBuilders.requiredNightAction("shabaloth_kill", TargetRules.exactlyLivingPlayers(2, true),
            TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.lockedDeferred(ResolutionStep.PROTECTION_AND_LETHAL),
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
        var poInput = new AbilityInputSpec(ActionWindow.NIGHT, poTargets,
            TargetSpec.playerList(0, 1, true, true),
            context -> isPoChargedForRound(context.ability(), context.session().round())
                ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true),
            ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT, AutomaticPassPolicy.DISABLED);
        AbilityBuilders.requiredNightAction("po_kill", poInput, AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ActionPolicy.lockedDeferred(ResolutionStep.PROTECTION_AND_LETHAL),
            (context, intent, effects) -> {
                var ability = context.ability();
                boolean charged = isPoChargedForRound(context.ability(), context.selectedRound());
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (!charged && targets.isEmpty()) {
                    effects.abilityMemory(new net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect.Set<>(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND, context.session().round()));
                } else if (charged) {
                    for (UUID target : targets) {
                        if (!context.session().player(target).alive()) continue;
                        effects.lethal(new LethalAttempt(intent.actorId(), target, "po_kill",
                            AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    }
                    effects.abilityMemory(new net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect.Remove(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND));
                } else {
                    effects.abilityMemory(new net.methanium.veiled.game.mechanics.action.effect.memory.AbilityMemoryEffect.Remove(intent.actorId(),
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
            ActionPolicy.lockedDeferred(ResolutionStep.PROTECTION_AND_LETHAL),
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
            ActionPolicy.information().withTargetValidation(net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy.SELECTION_ONLY),
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                var registration = context.registration().resolve(target);
                var pairs = net.methanium.veiled.game.knowledge.information.publicmodel.CandidateRoles.dreamerPairs(
                    context.session(), registration.roleId(), registration.team());
                observe(effects, intent.actorId(), target, ObservationType.CUSTOM, context.session().random().choose(pairs),
                    InformationRecipientPolicy.ALIVE_ONLY,
                    net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.dreamerPair(intent.actorId(), target));
                return true;
            });
    }

    static boolean isPoChargedForRound(net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance ability, int round) {
        Integer chargeRound = ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElse(null);
        return chargeRound != null && round == chargeRound + 1;
    }

}
