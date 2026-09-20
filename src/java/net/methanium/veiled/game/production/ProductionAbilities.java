package net.methanium.veiled.game.production;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityAvailability;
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
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ProtectionEffect;
import net.methanium.veiled.game.action.ReviveEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.action.StatusRemoval;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.information.InformationModificationPolicy;
import net.methanium.veiled.game.information.InformationQueries;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.Team;

public final class ProductionAbilities {
    private static boolean initialized;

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
        AbilityBuilders.startInfo("washerwoman_info", (context, intent, effects) -> {
            var candidates = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.VILLAGER)
                .toList();
            grantCandidate(context, intent.actorId(), effects, candidates, context.session().random());
            return true;
        });
        AbilityBuilders.startInfo("librarian_info", (context, intent, effects) -> {
            grantCandidateRole(context, intent.actorId(), effects, RoleArchetype.BURDENER, "librarian_none");
            return true;
        });
        AbilityBuilders.startInfo("investigator_info", (context, intent, effects) -> {
            grantCandidateRole(context, intent.actorId(), effects, RoleArchetype.ACCOMPLICE, "investigator_none");
            return true;
        });
        AbilityBuilders.startInfo("chef_info", (context, intent, effects) -> {
            List<net.methanium.veiled.game.player.GamePlayer> seats = context.session().seats().clockwise();
            int count = 0;
            for (int i = 0; i < seats.size(); i++) {
                var first = seats.get(i);
                var second = seats.get((i + 1) % seats.size());
                if (context.session().registration().resolve(intent.actorId(), first.id()).team() == Team.BAD
                        && context.session().registration().resolve(intent.actorId(), second.id()).team() == Team.BAD) count++;
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.startInfo("fortune_teller_setup", (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> player.id() != intent.actorId())
                .filter(player -> context.session().registration().resolve(intent.actorId(), player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) context.player(intent.actorId()).role().memory()
                .set(ProductionMemoryKeys.FORTUNE_RED_HERRING, context.session().random().choose(good).id());
            return true;
        });
        AbilityBuilders.startInfo("grandmother_setup", (context, intent, effects) -> {
            var good = context.session().players().stream()
                .filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.session().registration().resolve(intent.actorId(), player.id()).team() == Team.GOOD)
                .toList();
            if (!good.isEmpty()) {
                var linked = context.session().random().choose(good);
                context.player(intent.actorId()).role().memory()
                    .set(ProductionMemoryKeys.GRANDMOTHER_LINKED_PLAYER, linked.id());
                observe(effects, intent.actorId(), linked.id(), ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.session(), intent.actorId(), linked.id()),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            }
            return true;
        });
        AbilityBuilders.startInfo("clockmaker_info", (context, intent, effects) -> {
            var demons = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.INSTIGATOR).toList();
            var minions = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.ACCOMPLICE).toList();
            int distance = Integer.MAX_VALUE;
            for (var demon : demons) for (var minion : minions) {
                distance = Math.min(distance, context.session().seats().clockwiseDistance(demon.id(), minion.id()));
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT,
                InformationValue.integer(distance == Integer.MAX_VALUE ? 0 : distance),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.startInfo("godfather_info", (context, intent, effects) -> {
            List<String> roles = context.session().players().stream()
                .filter(player -> player.role().startingDefinition().archetype() == RoleArchetype.BURDENER)
                .map(player -> player.role().startingDefinition().id()).toList();
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.roles(roles),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.FIXED);
            return true;
        });
    }

    private static void nightlyInformation() {
        AbilityBuilders.nightlyInfo("empath_info", AbilityAvailability.ALWAYS, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            int count = 0;
            for (var neighbor : List.of(context.session().seats().previousAlive(owner), context.session().seats().nextAlive(owner))) {
                if (context.session().registration().resolve(owner.id(), neighbor.id()).team() == Team.BAD) count++;
            }
            observe(effects, owner.id(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("undertaker_info", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            var execution = context.session().history().executionToday(context.session().round());
            if (execution.isPresent() && execution.get().executedRole() != null) {
                observe(effects, intent.actorId(), execution.get().player(), ObservationType.PLAYER_ROLE,
                    InformationValue.role(execution.get().executedRole().roleId()), InformationRecipientPolicy.ALIVE_ONLY,
                    InformationModificationPolicy.MODIFIABLE);
            }
            return true;
        });
        AbilityBuilders.nightlyInfo("oracle_info", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            int count = (int) context.session().players().stream().filter(player -> !player.alive())
                .filter(player -> context.session().registration().resolve(intent.actorId(), player.id()).team() == Team.BAD).count();
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(count),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("town_crier_info", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            boolean value = context.session().history().nominationsToday(context.session().round()).stream()
                .anyMatch(record -> record.nominatorRole() != null
                    && record.nominatorRole().archetype() == RoleArchetype.ACCOMPLICE);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("flowergirl_info", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            boolean value = context.session().history().votesToday(context.session().round()).stream()
                .anyMatch(record -> record.lockedIntent() == VoteIntent.YES && record.voterRole() != null
                    && record.voterRole().archetype() == RoleArchetype.INSTIGATOR);
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("coroner_info", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            boolean value = context.session().history().deathsTonight(context.session().round()).stream()
                .anyMatch(record -> record.causedByGoodAbility());
            observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(value),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("spy_grimoire", AbilityAvailability.ALWAYS, (context, intent, effects) -> {
            observe(effects, intent.actorId(), null, ObservationType.CUSTOM,
                context.session().grimoire().snapshot(), InformationRecipientPolicy.ALIVE_ONLY,
                InformationModificationPolicy.FIXED);
            return true;
        });
        AbilityBuilders.nightlyInfo("juggler_result", AbilityAvailability.ALWAYS, (context, intent, effects) -> {
            var guesses = context.player(intent.actorId()).role().memory().getOrDefault(
                ProductionMemoryKeys.JUGGLER_GUESSES, List.of());
            int correct = 0;
            for (Object value : guesses) {
                var guess = (net.methanium.veiled.game.ability.PlayerRoleGuess) value;
                if (context.session().registration().resolve(intent.actorId(), guess.player()).roleId().equals(guess.roleId())) correct++;
            }
            observe(effects, intent.actorId(), null, ObservationType.COUNT_RESULT, InformationValue.integer(correct),
                InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
            return true;
        });
        AbilityBuilders.nightlyInfo("moonchild_resolve", AbilityAvailability.ALWAYS, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            owner.role().memory().get(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET).ifPresent(target -> {
                effects.lethal(new LethalAttempt(owner.id(), target, "moonchild_choice", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                owner.role().memory().remove(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET);
            });
            return true;
        });
        AbilityBuilders.nightlyInfo("shabaloth_revival", AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            var eligible = context.session().history().deaths().stream()
                .filter(death -> !context.session().player(death.victim()).alive())
                .filter(death -> death.sources().stream().anyMatch(source -> owner.id().equals(source.actor())
                    && "shabaloth_kill".equals(source.abilityId())))
                .map(death -> death.victim()).distinct().toList();
            if (!eligible.isEmpty()) effects.revive(new ReviveEffect(owner.id(), context.session().random().choose(eligible)));
            return true;
        });
    }

    private static void dayActions() {
        AbilityBuilders.dayAction("slayer_shot", TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.session().registration().resolve(intent.actorId(), target).archetype() == RoleArchetype.INSTIGATOR) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "slayer_shot", AttackKind.SPECIAL, LethalPolicy.UNSTOPPABLE));
                }
                return true;
            });
        AbilityBuilders.dayAction("gossip_statement", (context, target) -> target instanceof AbilityTarget.TextTarget,
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.TEXT, 0, 0, false, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_DAY, ActionVisibility.PUBLIC,
            (context, intent, effects) -> {
                effects.storyteller(new net.methanium.veiled.game.action.StorytellerRequestEffect(
                    intent.actorId(), net.methanium.veiled.game.storyteller.StorytellerResponseType.YES_NO,
                    "gossip_truth", ((AbilityTarget.TextTarget) intent.target()).text()));
                return true;
            });
        AbilityBuilders.dayAction("juggler_guesses", TargetRules.guessList(0, 5),
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.GUESS_LIST, 0, 5, false, false),
            AbilityAvailability.FIRST_DAY_ONLY, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            (context, intent, effects) -> {
                var guesses = ((AbilityTarget.GuessListTarget) intent.target()).guesses();
                context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.JUGGLER_GUESSES, guesses);
                return true;
            });
        AbilityBuilders.dayAction("artist_question", (context, target) -> target instanceof AbilityTarget.TextTarget,
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.TEXT, 0, 0, false, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER, ActionVisibility.PRIVATE,
            (context, intent, effects) -> {
                String question = ((AbilityTarget.TextTarget) intent.target()).text();
                effects.storyteller(new net.methanium.veiled.game.action.StorytellerRequestEffect(
                    intent.actorId(), net.methanium.veiled.game.storyteller.StorytellerResponseType.YES_NO,
                    "artist_answer", question));
                return true;
            });
        AbilityBuilders.dayAction("savant_request", (context, target) -> target instanceof AbilityTarget.TextTarget,
            new TargetSpec(net.methanium.veiled.game.ability.TargetInputKind.TEXT, 0, 0, false, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_DAY, ActionVisibility.PRIVATE,
            (context, intent, effects) -> {
                String prompt = ((AbilityTarget.TextTarget) intent.target()).text();
                effects.storyteller(new net.methanium.veiled.game.action.StorytellerRequestEffect(
                    intent.actorId(), net.methanium.veiled.game.storyteller.StorytellerResponseType.TEXT,
                    "savant_answer", prompt));
                return true;
            });
    }

    private static void nightActions() {
        AbilityBuilders.nightAction("fortune_teller_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, true, false),
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION,
            (context, intent, effects) -> {
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                UUID redHerring = context.player(intent.actorId()).role().memory()
                    .getOrDefault(ProductionMemoryKeys.FORTUNE_RED_HERRING, null);
                boolean demon = targets.stream().anyMatch(target ->
                    context.session().registration().resolve(intent.actorId(), target).archetype() == RoleArchetype.INSTIGATOR
                    || target.equals(redHerring));
                observe(effects, intent.actorId(), null, ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(demon),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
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
                if (!context.session().registration().resolve(intent.actorId(), guess.player()).roleId().equals(guess.roleId())) {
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
                    ProductionStatuses.INFORMATION_POISON, 1));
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
            AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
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
            boolean charged = context.ability().memory().getOrDefault(ProductionMemoryKeys.PO_CHARGED, false);
            if (!(target instanceof AbilityTarget.PlayerListTarget list)) return false;
            if (!charged && list.players().isEmpty()) return true;
            int count = charged ? 3 : 1;
            return list.players().size() == count && TargetRules.exactlyLivingPlayers(count, true).valid(context, target);
        };
        AbilityBuilders.nightAction("po_kill", poTargets,
            TargetSpec.playerList(0, 1, true, true),
            context -> context.ability().memory().getOrDefault(ProductionMemoryKeys.PO_CHARGED, false)
                ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                boolean charged = context.ability().memory().getOrDefault(ProductionMemoryKeys.PO_CHARGED, false);
                var targets = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                if (!charged && targets.isEmpty()) {
                    context.ability().memory().set(ProductionMemoryKeys.PO_CHARGED, true);
                } else if (charged) {
                    for (UUID target : targets) effects.lethal(new LethalAttempt(intent.actorId(), target, "po_kill",
                        AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                    context.ability().memory().set(ProductionMemoryKeys.PO_CHARGED, false);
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
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                String actual = context.session().registration().resolve(intent.actorId(), target).roleId();
                List<String> good = context.session().players().stream().map(player -> player.role().startingDefinition())
                    .filter(role -> role.team() == Team.GOOD).map(role -> role.id()).filter(role -> !role.equals(actual)).toList();
                List<String> bad = context.session().players().stream().map(player -> player.role().startingDefinition())
                    .filter(role -> role.team() == Team.BAD).map(role -> role.id()).filter(role -> !role.equals(actual)).toList();
                List<String> pair = new ArrayList<>();
                if (context.session().registration().resolve(intent.actorId(), target).team() == Team.GOOD) {
                    pair.add(actual); pair.add(bad.isEmpty() ? actual : context.session().random().choose(bad));
                } else {
                    pair.add(good.isEmpty() ? actual : context.session().random().choose(good)); pair.add(actual);
                }
                observe(effects, intent.actorId(), target, ObservationType.CUSTOM, InformationValue.roles(pair),
                    InformationRecipientPolicy.ALIVE_ONLY, InformationModificationPolicy.MODIFIABLE);
                return true;
            });
    }

    private static void eventAbilities() {
        AbilityBuilders.eventTrigger("ravenkeeper_info", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
                && death.player().equals(owner.id()), TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false),
            OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                observe(effects, intent.actorId(), target, ObservationType.PLAYER_ROLE,
                    InformationQueries.registeredRole(context.session(), intent.actorId(), target),
                    InformationRecipientPolicy.ALIVE_OR_DEAD, InformationModificationPolicy.MODIFIABLE);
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
                if (context.player(nomination.nominator()).role().definition().archetype() == RoleArchetype.VILLAGER) {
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
            (context, intent, effects) -> {
                var demons = context.session().players().stream().filter(player -> player.alive()
                    && context.session().registration().resolve(intent.actorId(), player.id()).archetype() == RoleArchetype.INSTIGATOR).toList();
                var decoys = context.session().players().stream().filter(player -> player.alive()
                    && !demons.contains(player)).toList();
                if (!demons.isEmpty() && !decoys.isEmpty()) {
                    List<UUID> pair = context.session().random().shuffled(List.of(demons.getFirst().id(), decoys.getFirst().id()));
                    observe(effects, intent.actorId(), null, ObservationType.CUSTOM, InformationValue.players(pair),
                        InformationRecipientPolicy.ALIVE_OR_DEAD, InformationModificationPolicy.MODIFIABLE);
                }
                return true;
            });
        AbilityBuilders.eventTrigger("moonchild_choice", AbilityTrigger.ON_DEATH, EventRules.OWNER_DEATH,
            TargetRules.OTHER_LIVING_PLAYER, TargetSpec.player(true, false), OwnerLifePolicy.ON_DEATH_ONLY,
            TriggerInteraction.PROMPTED, PromptVisibility.PUBLIC, (context, intent, effects) -> {
                UUID target = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                if (context.session().registration().resolve(intent.actorId(), target).team() != Team.GOOD) return true;
                if (context.event() instanceof GameEvent.PlayerDied death
                        && death.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION) {
                    effects.lethal(new LethalAttempt(intent.actorId(), target, "moonchild_choice", AttackKind.SPECIAL, LethalPolicy.NORMAL));
                } else context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.MOONCHILD_PENDING_TARGET, target);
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
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE).findFirst();
                successor.ifPresent(player -> effects.transform(new RoleTransformEffect(intent.actorId(), player.id(), "imp")));
                return true;
            });
        AbilityBuilders.eventTrigger("greater_imp_succession", AbilityTrigger.ON_DEATH,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerDied death
                && death.player().equals(owner.id()) && death.sources().stream().anyMatch(source ->
                    source.actor().equals(owner.id()) && "greater_imp_kill".equals(source.abilityId())), TargetRules.NONE,
            TargetSpec.none(), OwnerLifePolicy.ON_DEATH_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                context.session().players().stream().filter(player -> player.alive()
                    && player.role().definition().archetype() == RoleArchetype.ACCOMPLICE).findFirst()
                    .ifPresent(player -> effects.transform(new RoleTransformEffect(intent.actorId(), player.id(), "greater_imp")));
                return true;
            });
        AbilityBuilders.eventTrigger("witch_trigger", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof GameEvent.PlayerNominated nomination
                && owner.alive() && session.players().stream().filter(value -> value.alive()).count() > 3
                && session.statuses().find(session.player(nomination.nominator()), ProductionStatuses.WITCH_CURSE)
                    .map(status -> owner.id().equals(status.source())).orElse(false), TargetRules.NONE, TargetSpec.none(),
            OwnerLifePolicy.ALIVE_ONLY, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            (context, intent, effects) -> {
                var nomination = (GameEvent.PlayerNominated) context.event();
                effects.lethal(new LethalAttempt(intent.actorId(), nomination.nominator(), "witch_trigger", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                effects.removeStatus(new StatusRemoval(intent.actorId(), nomination.nominator(), ProductionStatuses.WITCH_CURSE));
                return true;
            });
        AbilityBuilders.nightlyEvent("gossip_night_kill",
            (session, owner, ability, event) -> event instanceof GameEvent.NightStep step
                && step.step() == ResolutionStep.PROTECTION_AND_LETHAL
                && owner.role().memory().getOrDefault(ProductionMemoryKeys.GOSSIP_PENDING, false),
            ResolutionStep.PROTECTION_AND_LETHAL, OwnerLifePolicy.ALIVE_ONLY,
            (context, intent, effects) -> {
                var living = context.session().players().stream().filter(player -> player.alive()).toList();
                if (!living.isEmpty()) effects.lethal(new LethalAttempt(intent.actorId(),
                    context.session().random().choose(living).id(), "gossip_night_kill", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                context.player(intent.actorId()).role().memory().set(ProductionMemoryKeys.GOSSIP_PENDING, false);
                return true;
            });
    }

    private static void grantCandidateRole(net.methanium.veiled.game.action.ResolutionContext context, UUID observer,
            net.methanium.veiled.game.action.ResolutionAccumulator effects, RoleArchetype archetype, String noneId) {
        var holders = context.session().players().stream()
            .filter(player -> player.role().startingDefinition().archetype() == archetype).toList();
        if (holders.isEmpty()) {
            effects.knowledge(new KnowledgeGrant(observer, new KnowledgeEntry(ObservationType.ROLE_ABSENT, null,
                InformationValue.text(noneId), noneId)));
            return;
        }
        grantCandidate(context, observer, effects, holders, context.session().random());
    }

    private static void grantCandidate(net.methanium.veiled.game.action.ResolutionContext context, UUID observer,
            net.methanium.veiled.game.action.ResolutionAccumulator effects,
            List<net.methanium.veiled.game.player.GamePlayer> holders,
            net.methanium.veiled.game.GameRandom random) {
        var holder = random.choose(holders);
        var decoys = context.session().players().stream().filter(player -> !player.id().equals(holder.id())).toList();
        if (decoys.isEmpty()) return;
        var players = random.shuffled(List.of(holder.id(), random.choose(decoys).id()));
        effects.knowledge(new KnowledgeGrant(observer, new KnowledgeEntry(ObservationType.CUSTOM, null,
            InformationQueries.candidateRole(players, holder.role().startingDefinition().id()), "starting_information")));
    }

    private static void observe(net.methanium.veiled.game.action.ResolutionAccumulator effects, UUID observer, UUID subject,
            ObservationType type, InformationValue value, InformationRecipientPolicy recipient,
            InformationModificationPolicy modification) {
        effects.observe(new ObservationRequest(observer, subject, type, value, recipient, modification));
    }
}
