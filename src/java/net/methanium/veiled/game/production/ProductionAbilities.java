package net.methanium.veiled.game.production;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityAvailabilityRule;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityRegistry;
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
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.ReviveEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.action.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.action.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.action.RoleMemorySetEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.action.StatusRemoval;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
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

public final class ProductionAbilities {
    private static boolean initialized;
    private static final AbilityAvailabilityRule MOONCHILD_PENDING = context ->
        context.actor().role().memory().get(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET).isPresent();

    private ProductionAbilities() {}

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
            for (var role : context.session().roleKnowledge().randomAbsentGoodVillagerRoles(
                    context.session().config().instigatorSafeClaimCount(), context.session().random())) {
                effects.knowledge(new KnowledgeGrant(intent.actorId(), new KnowledgeEntry(
                    ObservationType.ROLE_ABSENT, null, InformationValue.role(role.id()), "instigator_safe_claim")));
            }
            return true;
        });
        AbilityBuilders.startInfo("washerwoman_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                candidateTruth(context, intent.actorId(), RoleArchetype.VILLAGER, false), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.VILLAGER, ignored -> false));
            return true;
        });
        AbilityBuilders.startInfo("librarian_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                candidateTruth(context, intent.actorId(), RoleArchetype.BURDENER, true), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.BURDENER, PublicRosterPossibilities::librarianNoneCanBeTrue));
            return true;
        });
        AbilityBuilders.startInfo("investigator_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                candidateTruth(context, intent.actorId(), RoleArchetype.ACCOMPLICE, false), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.candidateRole(RoleArchetype.ACCOMPLICE, ignored -> false));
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
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.integerChoices(PublicRosterPossibilities.possibleChefCounts(context.session())));
            return true;
        });
        AbilityBuilders.startInfo("fortune_teller_setup", (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> player.role().definition().team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) context.player(intent.actorId()).role().memory()
                .set(ProductionMemoryKeys.FORTUNE_RED_HERRING, context.session().random().choose(good).id());
            return true;
        });
        AbilityBuilders.startInfo("grandmother_setup", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) {
                var linked = context.session().random().choose(good);
                effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), ProductionMemoryKeys.GRANDMOTHER_LINKED_PLAYER,
                    linked.id(), RoleMemoryEffectPolicy.FUNCTIONAL_ONLY));
                observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                    InformationValue.playerRoles(List.of(new net.methanium.veiled.game.information.PlayerRoleValue(
                        linked.id(), context.registration().resolve(linked.id()).roleId()))),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.goodPlayerRoleClaim());
            }
            return true;
        });
        AbilityBuilders.startInfo("clockmaker_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            requireRegistration(context, RoleArchetype.INSTIGATOR);
            requireRegistration(context, RoleArchetype.ACCOMPLICE);
            var demons = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.INSTIGATOR).toList();
            var minions = context.session().players().stream()
                .filter(player -> context.registration().resolve(player.id()).archetype() == RoleArchetype.ACCOMPLICE).toList();
            int distance = Integer.MAX_VALUE;
            for (var demon : demons) for (var minion : minions) {
                distance = Math.min(distance, context.session().seats().circularDistance(demon.id(), minion.id()));
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT,
                InformationValue.integer(distance), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.integerRange(1, context.session().players().size() / 2));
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
            observe(effects, owner.id(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.integerRange(0, neighbors.size()));
            return true;
        });
        AbilityBuilders.nightlyInfo("undertaker_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var execution = context.session().history().executionToday(context.session().round());
            if (execution.isPresent()) {
                UUID target = execution.get().player();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationDomains.anyPlausiblePublicRole());
            }
            return true;
        });
        AbilityBuilders.nightlyInfo("oracle_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            int count = (int) context.session().players().stream().filter(player -> !player.alive())
                .filter(player -> context.registration().resolve(player.id()).team() == Team.BAD).count();
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.integerChoices(PublicRosterPossibilities.possibleOracleCounts(context.session())));
            return true;
        });
        AbilityBuilders.nightlyInfo("town_crier_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().history().nominationsToday(context.session().round()).stream()
                .anyMatch(record -> record.nominatorRegistration() != null
                    && record.nominatorRegistration().archetype() == RoleArchetype.ACCOMPLICE);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
            return true;
        });
        AbilityBuilders.nightlyInfo("flowergirl_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().history().votesToday(context.session().round()).stream()
                .anyMatch(record -> record.lockedIntent() == VoteIntent.YES
                    && record.voterRegistration() != null
                    && record.voterRegistration().archetype() == RoleArchetype.INSTIGATOR);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
            return true;
        });
        AbilityBuilders.nightlyInfo("coroner_info", AbilityAvailability.NOT_FIRST_NIGHT, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            boolean value = context.session().history().deathsTonight(context.session().round()).stream()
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
                .get(ProductionMemoryKeys.JUGGLER_GUESSES).isPresent()
                && !context.actor().role().memory().getOrDefault(ProductionMemoryKeys.JUGGLER_RESULT_RESOLVED, false), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var guesses = context.player(intent.actorId()).role().memory().getOrDefault(
                ProductionMemoryKeys.JUGGLER_GUESSES, List.of());
            int correct = 0;
            for (Object value : guesses) {
                var guess = (net.methanium.veiled.game.ability.PlayerRoleGuess) value;
                if (context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) correct++;
            }
            ObservationRequest request = ObservationRequest.modifiable(intent.actorId(), null,
                ObservationType.COUNT_RESULT, InformationValue.integer(correct), InformationRecipientPolicy.ALIVE_ONLY,
                InformationDomains.integerRange(0, guesses.size()));
            if (context.player(intent.actorId()).role().memory()
                    .getOrDefault(ProductionMemoryKeys.JUGGLER_RESULT_UNRELIABLE, false)) {
                request = request.forcedUnreliable();
            }
            effects.observe(request);
            effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), ProductionMemoryKeys.JUGGLER_RESULT_RESOLVED,
                true, RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), ProductionMemoryKeys.JUGGLER_GUESSES,
                RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), ProductionMemoryKeys.JUGGLER_RESULT_UNRELIABLE,
                RoleMemoryEffectPolicy.ALWAYS));
            return true;
        });
        AbilityBuilders.nightlyEvent("moonchild_resolve", EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, OwnerLifePolicy.DEAD_ONLY, MOONCHILD_PENDING,
            (context, intent, effects) -> {
                var owner = context.player(intent.actorId());
                UUID target = owner.role().memory()
                    .get(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET).orElse(null);
                if (target == null) return false;
                owner.role().memory().remove(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET);
                var victim = context.session().findPlayer(target);
                if (victim != null && victim.alive()) {
                    effects.lethal(new LethalAttempt(owner.id(), target, "moonchild_resolve",
                        AttackKind.SPECIAL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.nightlyInfo("shabaloth_revival", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            var eligible = context.session().history().deaths().stream()
                .filter(death -> death.round() < context.session().round())
                .filter(death -> !context.session().player(death.victim()).alive())
                .filter(death -> death.sources().stream().anyMatch(source -> owner.id().equals(source.actor())
                    && "shabaloth_kill".equals(source.abilityId())))
                .map(death -> death.victim()).distinct().toList();
            if (!eligible.isEmpty() && context.session().random().chance(context.session().config().shabalothReviveChance())) {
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
        AbilityBuilders.dayAction("juggler_guesses", TargetRules.guessList(0, 5),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.GUESS_LIST, 0, 5, false, false),
            AbilityAvailability.FIRST_DAY_ONLY, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var guesses = ((AbilityTarget.GuessListTarget) intent.target()).guesses();
                effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), ProductionMemoryKeys.JUGGLER_GUESSES,
                    guesses, RoleMemoryEffectPolicy.ALWAYS));
                effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), ProductionMemoryKeys.JUGGLER_RESULT_UNRELIABLE,
                    context.dysfunctional(), RoleMemoryEffectPolicy.ALWAYS));
                return true;
            });
    }

    private static void nightActions() {
        AbilityBuilders.nightAction("fortune_teller_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID redHerring = context.player(intent.actorId()).role().memory()
                    .getOrDefault(ProductionMemoryKeys.FORTUNE_RED_HERRING, null);
                boolean demon = targets.stream().anyMatch(target ->
                    context.registration().resolve(target).archetype() == RoleArchetype.INSTIGATOR
                    || target.equals(redHerring));
                observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(demon),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationDomains.booleanResult());
                return true;
            });
        AbilityBuilders.nightAction("monk_protect", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                effects.protect(new ProtectionEffect(intent.actorId(), target, "monk_protect",
                    java.util.Set.of(AttackKind.DEMON_NIGHT_KILL)));
                return true;
            });
        AbilityBuilders.nightAction("gambler_guess", TargetRules.playerRoleGuess(false),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                var guess = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                if (!context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) {
                    effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "gambler_guess", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.nightAction("butler_choose", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.CONTROL,
            (context, intent, effects) -> {
                context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.BUTLER_MASTER,
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId());
                return true;
            });
        AbilityBuilders.nightAction("poisoner_poison", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, effects) -> {
                effects.status(new StatusApplication(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    ProductionStatuses.POISONED, 1));
                return true;
            });
        AbilityBuilders.nightAction("godfather_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().round() > 1 && context.session().history().deathsToday(context.session().round()).stream()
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
        AbilityBuilders.nightAction("witch_curse", TargetRules.LIVING_PLAYER, TargetSpec.player(true, false),
            context -> context.session().players().stream().filter(GamePlayer::alive).count() > 3,
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, effects) -> {
                effects.status(new StatusApplication(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    ProductionStatuses.WITCH_CURSE, 1));
                return true;
            });
        AbilityBuilders.nightAction("imp_kill", TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "imp_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightAction("shabaloth_kill", TargetRules.exactlyLivingPlayers(2, true),
            TargetSpec.exactlyPlayers(2, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                for (UUID target : ((AbilityTarget.PlayerListTarget) intent.target()).players()) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        TargetRule poTargets = (context, target) -> {
            boolean charged = poChargedTonight(context.session(), context.ability());
            if (!(target instanceof AbilityTarget.PlayerListTarget list)) return false;
            if (!charged && list.players().isEmpty()) return true;
            int count = charged ? 3 : 1;
            return list.players().size() == count && TargetRules.exactlyLivingPlayers(count, true).valid(context, target);
        };
        AbilityBuilders.nightAction("po_kill", poTargets,
            TargetSpec.playerList(0, 1, true, true),
            context -> poChargedTonight(context.session(), context.ability())
                ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                boolean charged = poChargedTonight(context.session(), context.ability());
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (!charged && targets.isEmpty()) {
                    context.ability().memory().set(ProductionMemoryKeys.PO_CHARGED, true);
                    context.ability().memory().set(ProductionMemoryKeys.PO_CHARGE_ROUND, context.session().round());
                } else if (charged) {
                    for (UUID target : targets) effects.lethal(new LethalAttempt(intent.actorId(), target, "po_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    context.ability().memory().set(ProductionMemoryKeys.PO_CHARGED, false);
                    context.ability().memory().remove(ProductionMemoryKeys.PO_CHARGE_ROUND);
                } else {
                    effects.lethal(new LethalAttempt(intent.actorId(), targets.getFirst(), "po_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
        AbilityBuilders.nightAction("greater_imp_kill", TargetRules.exactlyLivingPlayers(2, true),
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
            AbilityBuilders.nightAction("dreamer_info", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String actual = context.registration().resolve(target).roleId();
                String ownRole = context.player(intent.actorId()).role().apparentDefinition().id();
                List<String> good = context.session().publicPreset().possibleRoleIds().stream()
                    .map(net.methanium.veiled.game.role.RoleRegistry::get)
                    .filter(role -> role.team() == Team.GOOD).map(role -> role.id())
                    .filter(role -> !role.equals(actual) && !role.equals(ownRole)).toList();
                List<String> bad = context.session().publicPreset().possibleRoleIds().stream()
                    .map(net.methanium.veiled.game.role.RoleRegistry::get)
                    .filter(role -> role.team() == Team.BAD).map(role -> role.id())
                    .filter(role -> !role.equals(actual) && !role.equals(ownRole)).toList();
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
        AbilityBuilders.eventTrigger("ravenkeeper_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                && death.player().equals(owner.id()), TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.registration(), target),
                    InformationRecipientPolicy.ALIVE_OR_DEAD, InformationDomains.anyPlausiblePublicRole());
                return true;
            });
        AbilityBuilders.eventTrigger("virgin_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && nomination.nominee().equals(owner.id())
                && !owner.role().memory().getOrDefault(ProductionMemoryKeys.VIRGIN_USED, false), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.VIRGIN_USED, true);
                var nomination = (GameEvent.PlayerNominated) context.event();
                if (context.registration().resolve(nomination.nominator()).archetype() == RoleArchetype.VILLAGER) {
                    effects.execution(new ExecutionEffect(intent.actorId(), nomination.nominator(), true));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("grandmother_death", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.causedByDemonKill()
                && owner.role().memory().get(ProductionMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null) != null
                && death.player().equals(owner.role().memory().get(ProductionMemoryKeys.GRANDMOTHER_LINKED_PLAYER).orElse(null)),
            TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "grandmother_death", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.eventTrigger("sage_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.causedByDemonKill(), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                UUID demon = death.sources().stream()
                    .filter(source -> source.attackKind() == AttackKind.DEMON_NIGHT_KILL)
                    .map(net.methanium.veiled.game.death.DeathSource::actor)
                    .findFirst().orElse(null);
                if (demon == null) return false;
                var demons = context.session().players().stream().filter(player -> player.id().equals(demon)).toList();
                var decoys = context.session().players().stream().filter(player -> player.alive()
                    && !player.id().equals(demon)).toList();
                if (!demons.isEmpty() && !decoys.isEmpty()) {
                    List<UUID> pair = context.session().random().shuffled(List.of(demons.getFirst().id(), context.session().random().choose(decoys).id()));
                    observe(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.players(pair),
                        InformationRecipientPolicy.ALIVE_OR_DEAD, InformationDomains.playerList(2,
                            player -> player.alive() && !player.id().equals(intent.actorId())));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("moonchild_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false), OwnerLifePolicy.ON_DEATH_ONLY,
            TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, ActionVisibility.PUBLIC, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.registration().resolve(target).team() != Team.GOOD) return true;
                if (context.event() instanceof GameEvent.PlayerDied death
                        && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "moonchild_choice", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                } else context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET, target);
                return true;
            });
        AbilityBuilders.eventTrigger("butler_clear_master", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            OwnerLifePolicy.ON_DEATH_ONLY, -1, UseResetPolicy.NEVER, (context, intent, effects) -> {
                context.player(intent.actorId()).role().memory().remove(ProductionMemoryKeys.BUTLER_MASTER);
                return true;
            });
        AbilityBuilders.eventTrigger("scarlet_woman_change", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && owner.alive() && death.victimRole() != null
                && death.victimRole().archetype() == RoleArchetype.INSTIGATOR
                && death.livingBeforeBatch() >= 5, TargetRules.NONE, TargetSpec.none(), OwnerLifePolicy.ALIVE_ONLY,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, (context, intent, effects) -> {
                var death = (GameEvent.PlayerDied) context.event();
                effects.transform(new RoleTransformEffect(intent.actorId(), intent.actorId(), death.death().victimRole().roleId()));
                return true;
            });
        AbilityBuilders.eventTrigger("imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "imp_kill".equals(source.abilityId())), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var successor = context.session().players().stream().filter(player -> player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE).toList();
                if (!successor.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successor).id(), "imp"));
                return true;
            });
        AbilityBuilders.eventTrigger("greater_imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "greater_imp_kill".equals(source.abilityId())), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var successors = context.session().players().stream().filter(player -> player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE).toList();
                if (!successors.isEmpty()) effects.transform(new RoleTransformEffect(intent.actorId(),
                    context.session().random().choose(successors).id(), "greater_imp"));
                return true;
            });
        AbilityBuilders.eventTrigger("witch_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && owner.alive() && session.players().stream().filter(value -> value.alive()).count() > 3
                && session.statuses().find(session.player(nomination.nominator()), ProductionStatuses.WITCH_CURSE)
                    .map(status -> owner.id().equals(status.source())).orElse(false),
            OwnerLifePolicy.ALIVE_ONLY, -1, UseResetPolicy.NEVER,
            (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.lethal(new LethalAttempt(intent.actorId(), nomination.nominator(), "witch_trigger", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominator(), ProductionStatuses.WITCH_CURSE));
                return true;
            });
    }

    private static InformationValue candidateTruth(net.methanium.veiled.game.action.ResolutionContext context,
            UUID observer, RoleArchetype archetype, boolean allowNone) {
        var holders = context.session().players().stream()
            .filter(player -> context.registration().possibilities(player.id()).stream()
                .anyMatch(identity -> identity.archetype() == archetype)).toList();
        if (holders.isEmpty()) {
            if (allowNone) return InformationValue.candidateNone();
            throw new IllegalStateException("No holder exists for " + archetype);
        }
        var holder = context.session().random().choose(holders);
        var decoys = context.session().players().stream().filter(player -> !player.id().equals(holder.id())).toList();
        if (decoys.isEmpty()) throw new IllegalStateException("Candidate information needs a decoy");
        return InformationValue.candidateRole(
            context.session().random().shuffled(List.of(holder.id(), context.session().random().choose(decoys).id())),
            context.registration().resolveMatching(holder.id(), identity -> identity.archetype() == archetype)
                .orElseThrow().roleId());
    }

    private static void requireRegistration(net.methanium.veiled.game.action.ResolutionContext context,
            RoleArchetype archetype) {
        var candidates = context.session().players().stream()
            .filter(player -> context.registration().possibilities(player.id()).stream()
                .anyMatch(identity -> identity.archetype() == archetype)).toList();
        if (candidates.isEmpty()) throw new IllegalStateException("No possible registration for " + archetype);
        var chosen = context.session().random().choose(candidates);
        if (context.registration().resolveMatching(chosen.id(), identity -> identity.archetype() == archetype).isEmpty()) {
            throw new IllegalStateException("Could not establish required " + archetype + " registration");
        }
    }

    private static boolean poChargedTonight(net.methanium.veiled.game.GameSession session,
            net.methanium.veiled.game.ability.AbilityInstance ability) {
        boolean charged = ability.memory().getOrDefault(ProductionMemoryKeys.PO_CHARGED, false);
        Integer chargeRound = ability.memory().get(ProductionMemoryKeys.PO_CHARGE_ROUND).orElse(null);
        if (charged && (chargeRound == null || session.round() > chargeRound + 1)) {
            ability.memory().remove(ProductionMemoryKeys.PO_CHARGED);
            ability.memory().remove(ProductionMemoryKeys.PO_CHARGE_ROUND);
            return false;
        }
        return charged && chargeRound != null && session.round() == chargeRound + 1;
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
