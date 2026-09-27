package net.methanium.veiled.game.core;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityAvailabilityRule;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetRule;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.ReviveEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.action.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.action.RoleMemorySetEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.action.StatusRemoval;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.InformationQueries;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.GrimoireInformationDomains;
import net.methanium.veiled.game.information.PublicRosterPossibilities;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class CoreAbilities {
    private static boolean initialized;
    private static final AbilityAvailabilityRule MOONCHILD_PENDING = context ->
        context.actor().role().memory().get(CoreMemoryKeys.MOONCHILD_PENDING_TARGET).isPresent();

    private CoreAbilities() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        startInformation();
        nightlyInformation();
        dayActions();
        nightActions();
        eventAbilities();
    }

    private static void startInformation() {
        AbilityBuilders.startInfo("instigator_safe_claims", (context, intent, effects) -> {
            if (!InstigatorLeadership.isStartingLeader(context.session(), intent.actorId())) return true;
            for (var role : context.session().roleKnowledge().randomSafeClaimRoles(
                    CoreRoleParameters.INSTIGATOR_SAFE_CLAIM_COUNT, context.session().random())) {
                effects.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                    ObservationType.ROLE_ABSENT, null, InformationValue.role(role.id()), "instigator_safe_claim")));
            }
            return true;
        });
        AbilityBuilders.startInfo("washerwoman_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, RoleArchetype.VILLAGER);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.VILLAGER, session ->
                    PublicRosterPossibilities.registeredArchetypeCanBeAbsent(session, RoleArchetype.VILLAGER)));
            return true;
        });
        AbilityBuilders.startInfo("librarian_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, RoleArchetype.BURDENER);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.BURDENER, session ->
                    PublicRosterPossibilities.registeredArchetypeCanBeAbsent(session, RoleArchetype.BURDENER)));
            return true;
        });
        AbilityBuilders.startInfo("investigator_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var reading = candidateTruth(context, RoleArchetype.ACCOMPLICE);
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                reading.truth(), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.ACCOMPLICE, session ->
                    PublicRosterPossibilities.registeredArchetypeCanBeAbsent(session, RoleArchetype.ACCOMPLICE)));
            return true;
        });
        AbilityBuilders.startInfo("chef_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            List<net.methanium.veiled.game.player.GamePlayer> seats = context.session().seats().clockwise();
            int count = 0;
            for (int i = 0; i < seats.size(); i++) {
                var first = seats.get(i);
                var second = seats.get((i + 1) % seats.size());
                if (context.registration().resolve(first.id()).team() == Team.BAD
                        && context.registration().resolve(second.id()).team() == Team.BAD) count++;
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.integers(
                    PublicRosterPossibilities.possibleChefCounts(context.session())));
            return true;
        });
        AbilityBuilders.startInfo("fortune_teller_setup", (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> player.role().definition().team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                CoreMemoryKeys.FORTUNE_RED_HERRING, context.session().random().choose(good).id()));
            return true;
        });
        AbilityBuilders.startInfo("grandmother_setup", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) {
                var linked = context.session().random().choose(good);
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER, linked.id()));
                observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                    InformationValue.playerRoles(List.of(new net.methanium.veiled.game.information.PlayerRoleValue(
                        linked.id(), context.registration().resolve(linked.id()).roleId()))),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.goodPlayerRoleClaim());
            }
            return true;
        });
        AbilityBuilders.startInfo("clockmaker_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var instigators = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.INSTIGATOR).toList();
            var accomplices = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.ACCOMPLICE).toList();
            int distance = Integer.MAX_VALUE;
            for (var instigator : instigators) for (var accomplice : accomplices) {
                distance = Math.min(distance, context.session().seats().circularDistance(instigator.id(), accomplice.id()));
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT,
                InformationValue.integer(distance == Integer.MAX_VALUE ? 0 : distance),
                InformationRecipientPolicy.ALIVE_ONLY, CoreInformationDomains.clockmaker(context));
            return true;
        });
        AbilityBuilders.startInfo("godfather_info", (context, intent, effects) -> {
            List<String> roles = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.BURDENER)
                .map(player -> player.role().startingDefinition().id()).toList();
            observeFixed(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.roles(roles),
                InformationRecipientPolicy.ALIVE_ONLY);
            return true;
        });
    }

    private static void nightlyInformation() {
        AbilityBuilders.nightlyInfo("empath_info", AbilityAvailability.ALWAYS, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            java.util.Set<UUID> neighbors = new java.util.LinkedHashSet<>();
            var previous = context.session().seats().previousAlive(owner);
            var next = context.session().seats().nextAlive(owner);
            if (previous != null) neighbors.add(previous.id());
            if (next != null) neighbors.add(next.id());
            int count = 0;
            for (UUID neighbor : neighbors) {
                if (context.registration().resolve(neighbor).team() == Team.BAD) count++;
            }
            var domain = CoreInformationDomains.empath(context, neighbors.size());
            var request = net.methanium.veiled.game.action.ObservationRequest.modifiable(owner.id(), null,
                ObservationType.COUNT_RESULT, InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY, domain);
            net.methanium.veiled.game.information.InformationSafety.observeIfAmbiguous(context, effects, request);
            return true;
        });
        AbilityBuilders.nightlyInfo("undertaker_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var execution = context.session().ledger().executionToday(context.session().round());
            if (execution.isPresent()) {
                UUID target = execution.get().player();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.anyPublicRole());
            }
            return true;
        });
        AbilityBuilders.nightlyInfo("oracle_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            int count = (int) context.session().players().stream().filter(player -> !player.alive())
                .filter(player -> context.registration().resolve(player.id()).team() == Team.BAD).count();
            var request = net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(), null,
                ObservationType.COUNT_RESULT, InformationValue.integer(count), InformationRecipientPolicy.ALIVE_ONLY,
                CoreInformationDomains.oracle(context));
            net.methanium.veiled.game.information.InformationSafety.observeIfAmbiguous(context, effects, request);
            return true;
        });
        AbilityBuilders.nightlyInfo("town_crier_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().nominationsToday(context.session().round()).stream()
                .anyMatch(record -> record.nominatorRegistration() != null
                    && record.nominatorRegistration().archetype() == RoleArchetype.ACCOMPLICE);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
            return true;
        });
        AbilityBuilders.nightlyInfo("flowergirl_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().votesToday(context.session().round()).stream()
                .anyMatch(record -> record.lockedIntent() == VoteIntent.YES
                    && record.voterRegistration() != null
                    && record.voterRegistration().archetype() == RoleArchetype.INSTIGATOR);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
            return true;
        });
        AbilityBuilders.nightlyInfo("coroner_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().ledger().deathsTonight(context.session().round()).stream()
                .anyMatch(record -> record.causedByGoodAbility());
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
            return true;
        });
        AbilityBuilders.nightlyImmediateInfo("spy_grimoire", AbilityAvailability.ALWAYS,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                context.session().grimoire().snapshot(), InformationRecipientPolicy.ALIVE_ONLY,
                GrimoireInformationDomains.plausibleSnapshot());
            return true;
        });
        AbilityBuilders.nightlyInfo("juggler_result", context -> context.actor().role().memory()
                .get(CoreMemoryKeys.JUGGLER_GUESSES).isPresent()
                && !context.actor().role().memory().getOrDefault(CoreMemoryKeys.JUGGLER_RESULT_RESOLVED, false), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var guesses = context.player(intent.actorId()).role().memory().getOrDefault(
                CoreMemoryKeys.JUGGLER_GUESSES, List.of());
            int correct = 0;
            for (Object value : guesses) {
                var guess = (net.methanium.veiled.game.ability.PlayerRoleGuess) value;
                if (context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) correct++;
            }
            ObservationRequest request = ObservationRequest.modifiable(intent.actorId(), null,
                ObservationType.COUNT_RESULT, InformationValue.integer(correct), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.integerRange(0, guesses.size()));
            if (context.player(intent.actorId()).role().memory()
                    .getOrDefault(CoreMemoryKeys.JUGGLER_RESULT_UNRELIABLE, false)) {
                request = request.forcedUnreliable();
            }
            effects.observe(request);
            effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_RESULT_RESOLVED,
                true, RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_GUESSES,
                RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_RESULT_UNRELIABLE,
                RoleMemoryEffectPolicy.ALWAYS));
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
            if (!eligible.isEmpty() && context.session().random().chance(CoreRoleParameters.SHABALOTH_REVIVE_CHANCE)) {
                effects.revive(new ReviveEffect(owner.id(), context.session().random().choose(eligible)));
            }
            return true;
        });
    }

    private static void dayActions() {
        AbilityBuilders.dayAction("slayer_shot", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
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

    private static void nightActions() {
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
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID redHerring = context.player(intent.actorId()).role().memory()
                    .getOrDefault(CoreMemoryKeys.FORTUNE_RED_HERRING, null);
                boolean instigator = targets.stream().anyMatch(target ->
                    context.registration().resolve(target).archetype() == RoleArchetype.INSTIGATOR
                    || target.equals(redHerring));
                observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(instigator),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
                return true;
            });
        AbilityBuilders.requiredNightAction("monk_protect", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.protect(new ProtectionEffect(intent.actorId(), target, "monk_protect",
                    java.util.Set.of(AttackKind.DEMON_NIGHT_KILL)));
                return true;
            });
        AbilityBuilders.requiredNightAction("gambler_guess", TargetRules.playerRoleGuess(false),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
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
            AbilityAvailability.EVERY_SECOND_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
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
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                for (UUID target : ((AbilityTarget.PlayerListTarget) intent.target()).players()) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        TargetRule poTargets = (context, target) -> {
            if (!(target instanceof AbilityTarget.PlayerListTarget list)) return false;
            boolean charged = isPoChargedForRound(context.session(), context.ability());
            if (!charged && list.players().isEmpty()) return true;
            int count = charged ? 3 : 1;
            return list.players().size() == count && TargetRules.exactlyLivingPlayers(count, true).valid(context, target);
        };
        AbilityBuilders.requiredNightAction("po_kill", poTargets,
            TargetSpec.playerList(0, 1, true, true),
            context -> isPoChargedForRound(context.session(), context.ability())
                ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                var ability = context.ability();
                boolean charged = isPoChargedForRound(context.session(), context.ability());
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (!charged && targets.isEmpty()) {
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Set<>(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND, context.session().round()));
                } else if (charged) {
                    for (UUID target : targets) effects.lethal(new LethalAttempt(intent.actorId(), target, "po_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND));
                } else {
                    effects.abilityMemory(new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                        ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND));
                    effects.lethal(new LethalAttempt(intent.actorId(), targets.getFirst(), "po_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.requiredNightAction("greater_imp_kill", TargetRules.exactlyLivingPlayers(2, true),
            TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (targets.contains(intent.actorId())) {
                    effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "greater_imp_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                } else for (UUID target : targets) effects.lethal(new LethalAttempt(intent.actorId(), target,
                    "greater_imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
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
                    InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.dreamerPair());
                return true;
            });
    }

    private static void eventAbilities() {
        AbilityBuilders.eventTrigger("po_charge_expiry", AbilityTrigger.ON_MORNING, EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                context.session().player(intent.actorId()).abilities().stream()
                    .filter(ability -> ability.definition().id().equals("po_kill"))
                    .filter(ability -> {
                        Integer chargeRound = ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElse(null);
                        return chargeRound != null && context.session().round() > chargeRound + 1;
                    })
                    .forEach(ability -> effects.abilityMemory(
                        new net.methanium.veiled.game.action.AbilityMemoryEffect.Remove(intent.actorId(),
                            ability.instanceId(), CoreMemoryKeys.PO_CHARGE_ROUND)));
                return true;
            });
        AbilityBuilders.eventTrigger("ravenkeeper_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                && death.player().equals(owner.id()), TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(true, false),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            ActionVisibility.PRIVATE, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE,
            net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target),
                    InformationRecipientPolicy.ALIVE_OR_DEAD, InformationDomains.anyPublicRole());
                return true;
            });
        AbilityBuilders.eventTrigger("virgin_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id())
                && !owner.role().memory().getOrDefault(CoreMemoryKeys.VIRGIN_USED, false), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.VIRGIN_USED, true));
                var nomination = (GameEvent.PlayerNominated) context.event();
                if (context.registration().resolve(nomination.nominator()).archetype() == RoleArchetype.VILLAGER) {
                    effects.execution(new ExecutionEffect(intent.actorId(), nomination.nominator(), true));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("grandmother_death", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.causedByInstigatorKill()
                && owner.role().memory().get(CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null) != null
                && death.player().equals(owner.role().memory().get(CoreMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null)),
            TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "grandmother_death", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("sage_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.causedByInstigatorKill(), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                UUID instigator = death.sources().stream()
                    .filter(source -> source.attackKind() == AttackKind.DEMON_NIGHT_KILL)
                    .map(net.methanium.veiled.game.death.DeathSource::actor)
                    .findFirst().orElse(null);
                if (instigator == null) return false;
                var instigators = context.session().players().stream().filter(player -> player.id().equals(instigator)).toList();
                var decoys = context.session().players().stream().filter(player -> player.alive()
                    && !player.id().equals(instigator)).toList();
                if (!instigators.isEmpty() && !decoys.isEmpty()) {
                    List<UUID> pair = java.util.stream.Stream.of(instigators.getFirst().id(),
                        context.session().random().choose(decoys).id())
                        .sorted(java.util.Comparator.comparingInt(id -> context.session().player(id).seatIndex()))
                        .toList();
                    observe(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.players(pair),
                    InformationRecipientPolicy.ALIVE_OR_DEAD, InformationDomains.playerList(2,
                        player -> !player.id().equals(intent.actorId())));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("moonchild_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.publicPlayer(true, false), OwnerLifePolicy.ON_DEATH_ONLY,
            TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, ActionVisibility.PUBLIC, ChoiceRequirement.REQUIRED,
            PromptTimeoutPolicies.WAIT_CONNECTED_RANDOM_DISCONNECTED_OR_SKIP_IF_NONE,
            net.methanium.veiled.game.ability.TargetValidationPolicy.SELECTION_ONLY,
            DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.player(target).role().definition().team() != Team.GOOD) return true;
                if (context.event() instanceof GameEvent.PlayerDied death
                        && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "moonchild_choice", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                } else effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.MOONCHILD_PENDING_TARGET, target));
                return true;
            });
        AbilityBuilders.eventTrigger("butler_clear_master", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            OwnerLifePolicy.ON_DEATH_ONLY, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Remove(intent.actorId(), CoreMemoryKeys.BUTLER_MASTER));
                return true;
            });
        AbilityBuilders.eventTrigger("scarlet_woman_change", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && owner.alive() && InstigatorSuccessionRules.scarletClaimsThisDeath(
                    session, owner.id(), death.death()), TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                effects.transform(new RoleTransformEffect(intent.actorId(), intent.actorId(), death.death().victimRole().roleId()));
                return true;
            });
        AbilityBuilders.eventTrigger("imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "imp_kill".equals(source.abilityId()))
                && InstigatorSuccessionRules.isFirstSelfSuccessionDeathInBatch(session, death.death()), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                if (InstigatorSuccessionRules.hasLivingInstigator(context.session())) return true;
                var successor = context.session().players().stream().filter(player -> player.role() != null && player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
                    .filter(player -> !InstigatorSuccessionRules.reservedForScarletClaim(
                        context.session(), player.id(), death.death())).toList();
                if (!successor.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successor).id(), "imp"));
                return true;
            });
        AbilityBuilders.eventTrigger("greater_imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "greater_imp_kill".equals(source.abilityId()))
                && InstigatorSuccessionRules.isFirstSelfSuccessionDeathInBatch(session, death.death()), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                if (InstigatorSuccessionRules.hasLivingInstigator(context.session())) return true;
                var successors = context.session().players().stream().filter(player -> player.role() != null && player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
                    .filter(player -> !InstigatorSuccessionRules.reservedForScarletClaim(
                        context.session(), player.id(), death.death())).toList();
                if (!successors.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successors).id(), "greater_imp"));
                return true;
            });
        AbilityBuilders.eventTrigger("witch_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && owner.alive() && session.players().stream().filter(value -> value.alive()).count() > 3
                && session.statuses().find(session.player(nomination.nominator()), CoreStatuses.WITCH_CURSE, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.lethal(new LethalAttempt(intent.actorId(), nomination.nominator(), "witch_trigger", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominator(), CoreStatuses.WITCH_CURSE));
                return true;
            });
        AbilityBuilders.eventTrigger("vote_curse_trigger", AbilityTrigger.ON_VOTE_PROGRESS,
            (session, owner, ability, event) -> {
                if (!(event instanceof GameEvent.VoteProgressed progressed) || !progressed.current().qualified()) return false;
                return voteCurseTarget(session, owner.id())
                    .filter(target -> session.player(target).alive())
                    .filter(progressed.current()::effectiveYes)
                    .isPresent();
            }, OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            (context, intent, effects) -> {
                UUID target = voteCurseTarget(context.session(), intent.actorId()).orElse(null);
                if (target == null || !context.session().player(target).alive()) return false;
                effects.removeStatus(new StatusRemoval(intent.actorId(), target, CoreStatuses.VOTE_CURSE));
                effects.lethal(new LethalAttempt(intent.actorId(), target, "vote_curse_trigger",
                    AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("agitator_nomination_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.statuses().find(session.player(nomination.nominee()), CoreStatuses.AGITATOR_MARK, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominee(), CoreStatuses.AGITATOR_MARK));
                effects.nominationPlacement(new net.methanium.veiled.game.action.NominationPlacementEffect(
                    nomination.nominationId(), new net.methanium.veiled.game.meeting.BoardPlacementEffect(
                        intent.actorId(), "agitator_nomination_trigger",
                        net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.NOMINATION, true, 1)));
                return true;
            });
        AbilityBuilders.eventTrigger("agitator_vote_trigger", AbilityTrigger.ON_VOTE_LOCK,
            (session, owner, ability, event) -> event instanceof GameEvent.VoteLocked vote
                && vote.voter().equals(owner.id()) && vote.baseYes()
                && session.statuses().find(session.player(vote.nominee()), CoreStatuses.AGITATOR_MARK, owner.id()).isPresent(),
            OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                var vote = (GameEvent.VoteLocked) context.event();
                effects.removeStatus(new StatusRemoval(intent.actorId(), vote.nominee(), CoreStatuses.AGITATOR_MARK));
                effects.nominationPlacement(new net.methanium.veiled.game.action.NominationPlacementEffect(
                    vote.nominationId(), new net.methanium.veiled.game.meeting.BoardPlacementEffect(
                        intent.actorId(), "agitator_vote_trigger",
                        net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.BASE_YES, true, 1)));
                return true;
            });
    }

    private static java.util.Optional<UUID> voteCurseTarget(GameSession session, UUID owner) {
        return session.players().stream().filter(GamePlayer::alive)
            .filter(player -> session.statuses().find(player, CoreStatuses.VOTE_CURSE, owner).isPresent())
            .map(GamePlayer::id).findFirst();
    }

    private record CandidateReading(InformationValue truth) {}

    private static CandidateReading candidateTruth(net.methanium.veiled.game.action.ResolutionContext context,
            RoleArchetype archetype) {
        var holders = context.session().players().stream()
            .filter(player -> context.registration().resolve(player.id()).archetype() == archetype).toList();
        if (holders.isEmpty()) {
            return new CandidateReading(InformationValue.candidateNone());
        }
        var holder = context.session().random().choose(holders);
        var decoys = context.session().players().stream().filter(player -> !player.id().equals(holder.id())).toList();
        if (decoys.isEmpty()) throw new IllegalStateException("Candidate information needs a decoy");
        UUID decoy = context.session().random().choose(decoys).id();
        List<UUID> pair = java.util.stream.Stream.of(holder.id(), decoy)
            .sorted(java.util.Comparator.comparingInt(id -> context.session().player(id).seatIndex()))
            .toList();
        return new CandidateReading(InformationValue.candidateRole(pair,
            context.registration().resolve(holder.id()).roleId()));
    }

    private static boolean isPoChargedForRound(net.methanium.veiled.game.GameSession session,
            net.methanium.veiled.game.ability.AbilityInstance ability) {
        Integer chargeRound = ability.memory().get(CoreMemoryKeys.PO_CHARGE_ROUND).orElse(null);
        return chargeRound != null && session.round() == chargeRound + 1;
    }

    private static void observe(net.methanium.veiled.game.action.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient,
            InformationDomain domain) {
        effects.observe(ObservationRequest.modifiable(observer, subject, type, value, recipient, domain));
    }

    private static void observeFixed(net.methanium.veiled.game.action.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient) {
        effects.observe(ObservationRequest.fixed(observer, subject, type, value, recipient));
    }
}
