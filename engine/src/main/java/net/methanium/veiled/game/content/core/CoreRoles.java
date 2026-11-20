package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.definition.InformationRoleDefinitions;
import net.methanium.veiled.game.content.core.roles.definition.ControlRoleDefinitions;
import net.methanium.veiled.game.content.core.roles.definition.IdentityRoleDefinitions;
import net.methanium.veiled.game.content.core.roles.definition.DefenseRoleDefinitions;

import net.methanium.veiled.game.content.core.roles.policies.MastermindWinRules;
import net.methanium.veiled.game.content.core.roles.policies.ZealotVote;
import net.methanium.veiled.game.content.core.roles.policies.FangGuSuccession;

import net.methanium.veiled.game.content.core.roles.setup.RoleSetupConstraints;
import net.methanium.veiled.game.content.core.rules.MayorGeneralWins;

import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleInstance;

import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.rules.LethalImmunityRule;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationContext;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationModifier;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.meeting.board.BoardQualificationRule;
import net.methanium.veiled.game.mechanics.meeting.board.BoardQualificationBlock;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleDefinitions;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.definition.RoleTextKeys;
import net.methanium.veiled.game.content.role.setup.RoleSetupHook;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifier;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule;

public final class CoreRoles {
    private static boolean initialized;

    private CoreRoles() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        villager("washerwoman", scores(1, 4, 4), "washerwoman_info");
        villager("librarian", scores(1, 4, 4), "librarian_info");
        villager("investigator", scores(1, 4, 3), "investigator_info");
        villager("chef", scores(1, 4, 4), "chef_info");
        villager("empath", scores(1, 4, 3), "empath_info");
        villager("bellkeeper", RoleScores.UNSCORED, "bellkeeper_info");
        constrainedVillager("fortune_teller", scores(2, 4, 3), List.of("fortune_teller_setup", "fortune_teller_info"),
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(1, identity -> identity.team() == Team.GOOD));
        villager("undertaker", scores(1, 4, 3), "undertaker_info");
        villager("monk", scores(2, 4, 4), "monk_protect");
        villager("ravenkeeper", scores(1, 4, 3), "ravenkeeper_info");
        villager("virgin", scores(1, 4, 1), "virgin_trigger");
        villager("slayer", scores(1, 4, 3), "slayer_shot");
        RoleRegistry.register(RoleDefinitions.unmodified("soldier", text("soldier"), Team.GOOD, RoleArchetype.VILLAGER,
            List.of(), scores(0, 4, 4)).withLethalImmunities(
                List.of(RoleModifierBinding.aliveOnly("soldier_immunity", soldierImmunity()))));
        register("mayor", RoleArchetype.VILLAGER, Team.GOOD, scores(1, 4, 4), List.of(), RosterModifiers.NONE,
            List.of(), List.of(RoleModifierBinding.aliveOnly("mayor_interceptor", mayorInterceptor())), List.of(), List.of(),
            RoleSetupHooks.NONE, List.of(MayorGeneralWins.MAYOR_NO_EXECUTION),
            List.of(MayorGeneralWins.MAYOR_FINAL_THREE_HOLD));
        constrainedVillager("grandmother", scores(1, 4, 3), List.of("grandmother_setup", "grandmother_death"),
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(1, identity -> identity.team() == Team.GOOD));
        villager("gambler", scores(2, 4, 3), "gambler_guess");
        villager("oracle", scores(1, 4, 3), "oracle_info");
        villager("clockmaker", scores(1, 3, 3), "clockmaker_info");
        villager("juggler", scores(2, 3, 3), "juggler_guesses", "juggler_result");
        constrainedVillager("sage", scores(1, 4, 3), "sage_info",
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(2, identity -> true));
        villager("town_crier", scores(1, 2, 3), "town_crier_info");
        villager("flowergirl", scores(1, 2, 3), "flowergirl_info");
        villager("dreamer", scores(2, 2, 2), "dreamer_info");
        villager("coroner", scores(1, 4, 3), "coroner_info");
        constrainedVillager("steward", scores(1, 4, 4), "steward_info",
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(1, role -> role.team() == Team.GOOD));
        constrainedVillager("knight", scores(1, 4, 4), "knight_info",
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(2, role -> role.archetype() != RoleArchetype.INSTIGATOR));
        constrainedVillager("noble", scores(1, 4, 4), "noble_info",
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(2, role -> role.team() == Team.GOOD),
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(1, role -> role.team() == Team.BAD));
        constrainedVillager("shugenja", scores(1, 4, 4), "shugenja_info",
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.otherRegistrations(1, role -> role.team() == Team.BAD));
        villager("seamstress", scores(2, 3, 4), "seamstress_info");
        villager("chambermaid", scores(2, 2, 3), "chambermaid_info");
        villager("nightwatchman", scores(1, 3, 1), "nightwatchman_info");
        villager("exorcist", scores(2, 3, 3), "exorcist_choose");
        villager("professor", scores(2, 2, 1), "professor_revive");
        RoleRegistry.register(new RoleDefinition("advocate", text("advocate"),
            Team.GOOD, RoleArchetype.VILLAGER, List.of("advocate_choose"), RosterModifiers.NONE, List.of(),
             List.of(RoleModifierBinding.persistsAfterDeath("advocate_protection", advocateProtection())), List.of(), List.of(), List.of(),
            scores(2, 2, 2), RoleSetupHooks.NONE, List.of(), List.of()));

        burdener("farmer", scores(1, 2, 3), "farmer_succession");
        RoleRegistry.register(RoleDefinitions.unmodified("butler", text("butler"), Team.GOOD, RoleArchetype.BURDENER,
            List.of("butler_pick_master", "butler_clear_master"), scores(1, 4, 4)).withVoteModifiers(
                List.of(RoleModifierBinding.aliveOnly("butler_vote", butlerVote()))).withConcepts(net.methanium.veiled.game.knowledge.presentation.RuleConcept.VOTE_COUNT_MODIFIER));
        RoleRegistry.register(new RoleDefinition("drunk", text("drunk"), Team.GOOD, RoleArchetype.BURDENER,
            List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), scores(2, 4, 2), drunkSetup(), List.of(), List.of())
            .withSetupConstraints(net.methanium.veiled.game.content.role.setup.RoleSetupConstraints.apparentVillager()));
        register("recluse", RoleArchetype.BURDENER, Team.GOOD, scores(2, 4, 4), List.of(), RosterModifiers.NONE,
             List.of(), List.of(), List.of(RoleModifierBinding.persistsAfterDeath("recluse_registration", recluseRegistration())), List.of(),
            RoleSetupHooks.NONE, List.of(), List.of());
        register("saint", RoleArchetype.BURDENER, Team.GOOD, scores(1, 4, 4), List.of("saint_execution_qualify"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(StandardWinRules.SAINT_EXECUTED), List.of());
        burdener("moonchild", scores(2, 3, 2), "moonchild_choice");
        burdener("tinkerer", RoleScores.UNSCORED, "tinkerer_morning_check", "tinkerer_meeting_check",
            "tinkerer_evening_check",
            "tinkerer_nominate_check", "tinkerer_nominated_check", "tinkerer_yes_vote_check",
            "tinkerer_board_check", "tinkerer_early_end_check", "tinkerer_targeted_check",
            "tinkerer_death_check");
        RoleRegistry.register(RoleDefinitions.unmodified("snitch", text("snitch"), Team.GOOD, RoleArchetype.BURDENER, List.of("snitch_safe_claims"), scores(0, 4, 4))
            .withSetupConstraints(RoleSetupConstraints.snitchClaims()));
        RoleRegistry.register(RoleDefinitions.unmodified("zealot", text("zealot"), Team.GOOD, RoleArchetype.BURDENER,
            List.of(), scores(1, 4, 4)).withVoteModifiers(
                List.of(RoleModifierBinding.aliveOnly("zealot_vote", ZealotVote.zealotVote()))).withConcepts(net.methanium.veiled.game.knowledge.presentation.RuleConcept.VOTE_COUNT_MODIFIER));
        register("klutz", RoleArchetype.BURDENER, Team.GOOD, scores(1, 4, 2), List.of("klutz_choice"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());

        accomplice("poisoner", scores(2, 4, -1), "poisoner_poison");
        register("spy", RoleArchetype.ACCOMPLICE, Team.BAD, scores(3, 4, -1), List.of("spy_grimoire"), RosterModifiers.NONE,
             List.of(), List.of(), List.of(RoleModifierBinding.aliveOnly("spy_registration", spyRegistration())), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
        accomplice("scarlet_woman", scores(1, 4, -1), "scarlet_woman_change");
        accomplice("baron", scores(0, 4, -1), RosterModifiers.BARON);
        accomplice("godfather", scores(2, 4, -1), List.of("godfather_info", "godfather_kill"), RosterModifiers.GODFATHER,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
        accomplice("assassin", scores(1, 4, -1), "assassin_kill");
        accomplice("witch", scores(2, 4, -1), "witch_curse", "witch_trigger");
        accomplice("harridan", scores(2, 4, -1), "vote_curse", "vote_curse_trigger");
        accomplice("agitator", scores(3, 2, -1), "agitator_choose", "agitator_nomination_trigger", "agitator_vote_trigger");
        register("mastermind", RoleArchetype.ACCOMPLICE, Team.BAD, scores(3, 3, -1),
            List.of("mastermind_activate", "mastermind_followup_execution", "mastermind_clear"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(MastermindWinRules.MASTERMIND_WIN), List.of(MastermindWinRules.MASTERMIND_HOLD));

        instigator("imp", scores(2, 4, -1), "imp_kill", "imp_succession");
        instigator("hydra", RoleScores.UNSCORED, hydraSetup(), "hydra_resolve", "hydra_execution_succession");
        instigator("shabaloth", scores(2, 1, -1), "shabaloth_kill", "shabaloth_revival");
        instigator("po", scores(3, 1, -1), "po_kill", "po_charge_expiry");
        instigator("greater_imp", scores(2, 2, -1), "greater_imp_kill", "greater_imp_succession");
        instigator("fang_gu", scores(3, 2, -1), RosterModifiers.EXTRA_BURDENER,
             List.of(RoleModifierBinding.persistsAfterDeath("fang_gu_jump", FangGuSuccession.fangGuJump())), "fang_gu_kill");

        villager("hostess", scores(1, 3, 4), "hostess_protection");
        burdener("taster", scores(2, 3, 3), "taster_choose");
        villager("innkeeper", scores(2, 3, 4), "innkeeper_choose");
        burdener("mourner", scores(1, 3, 4), "mourner_poison");
        burdener("beloved", scores(1, 3, 4), "beloved_poison");
        villager("bodyguard", scores(2, 3, 4), "bodyguard_guard");
        RoleRegistry.register(RoleDefinitions.unmodified("pardoner", text("pardoner"), Team.GOOD, RoleArchetype.VILLAGER, List.of("pardoner_choose"), scores(2, 3, RoleScores.MIMICRY_NOT_APPLICABLE)));
        register("fearmonger", RoleArchetype.ACCOMPLICE, Team.BAD,
            scores(3, 3, RoleScores.MIMICRY_NOT_APPLICABLE), List.of("fearmonger_choose", "fearmonger_bind_nomination"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
        register("goblin", RoleArchetype.ACCOMPLICE, Team.BAD,
            scores(2, 3, RoleScores.MIMICRY_NOT_APPLICABLE), List.of("goblin_activate"), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
        instigator("adder", scores(3, 3, RoleScores.MIMICRY_NOT_APPLICABLE), "adder_poison");
        instigatorWithoutStandardFinalThree("general", scores(4, 1, RoleScores.MIMICRY_NOT_APPLICABLE),
            List.of(MayorGeneralWins.GENERAL_WIN));
        RoleRegistry.register(RoleDefinitions.unmodified("lookout", text("lookout"), Team.GOOD, RoleArchetype.VILLAGER, List.of("lookout_info"), scores(2, 3, 3))
            .withSetupConstraints(RoleSetupConstraints.lookoutRolePool()));
        InstigatorRoleDefinitions.register();
        AccompliceRoleDefinitions.register();
        InformationRoleDefinitions.registerAuditor();
        InformationRoleDefinitions.registerApothecary();
        InformationRoleDefinitions.registerInfiltrator();
        InformationRoleDefinitions.registerSentinel();
        InformationRoleDefinitions.registerCartographer();
        ControlRoleDefinitions.registerBallotThief();
        ControlRoleDefinitions.registerForger();
        ControlRoleDefinitions.registerCensor();
        ControlRoleDefinitions.registerIceWitch();
        IdentityRoleDefinitions.registerHostage();
        IdentityRoleDefinitions.registerOvereager();
        IdentityRoleDefinitions.registerGoon();
        IdentityRoleDefinitions.registerGoonBurdener();
        IdentityRoleDefinitions.registerGoodTwin();
        IdentityRoleDefinitions.registerEvilTwin();
        IdentityRoleDefinitions.registerPotentialManAccomplice();
        IdentityRoleDefinitions.registerPotentialManBurdener();
        IdentityRoleDefinitions.registerPotentialManVillager();
        IdentityRoleDefinitions.registerMummer();
        DefenseRoleDefinitions.registerDoubter();
        DefenseRoleDefinitions.registerFool();
        DefenseRoleDefinitions.registerForgetful();
        CoreRoles.instigator("headsman", RoleScores.UNSCORED, "headsman_kill");
        CoreRoles.instigator("reaper", RoleScores.UNSCORED, "reaper_kill", "reaper_execution_attack");
        CoreRoles.instigator("mimic", RoleScores.UNSCORED, "mimic_kill", "mimic_disguise");
        CoreRoles.instigator("harbinger", RoleScores.UNSCORED, "harbinger_mark", "harbinger_kill");
        CoreSelectedRoles.initialize();
        CoreSupplementalRoles.roles();
    }

    private static RoleScores scores(int complexity, int stability, int mimicry) {
        return new RoleScores(complexity, stability, mimicry);
    }

    private static BoardQualificationRule advocateProtection() {
        return context -> {
            var nominee = context.session().player(context.nomination().nominee());
            var protection = context.session().statuses()
                .find(nominee, CoreStatuses.ADVOCATE_PROTECTION, context.owner().id());
            if (protection.isEmpty() || context.baseYes(context.owner().id())) return java.util.Optional.empty();
            var status = protection.get();
            var source = status.source();
            return java.util.Optional.of(new BoardQualificationBlock(source.actor(),
                context.owner().role().definition().id(), "advocate_requires_base_yes",
                source.abilityInstanceId(), source.abilityId(), status.definition().id(), status.appliedRound()));
        };
    }

    private static LethalImmunityRule soldierImmunity() {
        return (context, attempt) -> attempt.attackKind() == AttackKind.DEMON_NIGHT_KILL;
    }

    private static DeathInterceptor mayorInterceptor() {
        return (context, request) -> {
            if (!request.replaceable() || !request.victim().equals(context.owner().id())
                    || request.sources().stream().noneMatch(source -> source.attackKind() == AttackKind.DEMON_NIGHT_KILL)) {
                return new DeathInterception.Unchanged(request);
            }
            var replacement = context.session().players().stream()
                .filter(player -> player.alive() && !player.id().equals(context.owner().id())).toList();
            if (replacement.isEmpty() || !context.session().random().chance(CoreRoleParameters.MAYOR_REDIRECT.asDouble())) {
                return new DeathInterception.Unchanged(request);
            }
            return new DeathInterception.Redirected(request.retarget(context.session().random().choose(replacement).id(), null));
        };
    }

    private static VoteModifier butlerVote() {
        return lock -> {
            if (lock.voter().role().memory().get(CoreMemoryKeys.BUTLER_MASTER_DAY).orElse(-1) != lock.session().round())
                return net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot.identity();
            UUID master = lock.voter().role().memory().get(CoreMemoryKeys.BUTLER_MASTER).orElse(null);
            if (master == null) return net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot.identity();
            return new net.methanium.veiled.game.mechanics.meeting.voting.state.ButlerVoteSnapshot(master);
        };
    }

    private static RoleSetupHook drunkSetup() {
        return (session, player, role) -> {
            RoleDefinition apparent = session.absentGoodRoles().reserve("drunk:" + player.id(), role.definition());
            role.setApparentDefinition(apparent);
            player.nextRoleGeneration();
            for (AbilityInstance ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
            player.abilities().clear();
            for (String abilityId : apparent.abilityIds()) {
                AbilityInstance ability = session.newAbilityInstance(player, session.content().ability(abilityId));
                ability.setExecutionMode(AbilityExecutionMode.DUD);
                player.abilities().add(ability);
            }
        };
    }

    private static RegistrationModifier recluseRegistration() {
        return RegistrationModifier.alternatives(role -> role.team() == Team.BAD
            && (role.archetype() == RoleArchetype.ACCOMPLICE || role.archetype() == RoleArchetype.INSTIGATOR));
    }

    private static RegistrationModifier spyRegistration() {
        return RegistrationModifier.alternatives(role -> role.team() == Team.GOOD && role.archetype() == RoleArchetype.VILLAGER);
    }

    static RoleTextKeys text(String id) {
        String timing = switch (id) {
            case "washerwoman", "librarian", "investigator", "chef", "clockmaker", "steward", "knight", "noble", "shugenja" -> "timing.veiled.start";
            case "snitch" -> "timing.veiled.game_start";
            case "seamstress", "nightwatchman" -> "timing.veiled.once_per_game_night";
            case "professor" -> "timing.veiled.once_per_game_night_except_first";
            case "chambermaid" -> "timing.veiled.each_night";
            case "exorcist" -> "timing.veiled.each_night_except_first";
            case "farmer" -> "timing.veiled.when_die_at_night";
            case "zealot" -> "timing.veiled.passive";
            case "mastermind" -> "timing.veiled.instigator_executed";
            case "klutz" -> "timing.veiled.when_die";
            case "fang_gu" -> "timing.veiled.start_each_night_except_first";
            case "empath", "bellkeeper", "fortune_teller", "dreamer", "poisoner" -> "timing.veiled.each_night";
            case "undertaker", "monk", "gambler", "oracle", "town_crier", "flowergirl", "coroner" ->
                "timing.veiled.each_night_except_first";
            case "ravenkeeper" -> "timing.veiled.when_die_at_night";
            case "virgin" -> "timing.veiled.first_nomination";
            case "slayer" -> "timing.veiled.once_per_game_open_day";
            case "soldier", "recluse", "saint" -> "timing.veiled.passive";
            case "mayor" -> "timing.veiled.passive_final_three";
            case "grandmother" -> "timing.veiled.start_passive";
            case "juggler" -> "timing.veiled.first_day_following_night";
            case "sage" -> "timing.veiled.when_instigator_kills_you";
            case "advocate", "butler", "witch", "harridan", "agitator" -> "timing.veiled.each_night_following_day";
            case "drunk" -> "timing.veiled.always";
            case "moonchild" -> "timing.veiled.when_die";
            case "tinkerer" -> "timing.veiled.triggered_death_checks";
            case "spy" -> "timing.veiled.each_night_passive";
            case "scarlet_woman" -> "timing.veiled.when_instigator_dies";
            case "baron" -> "timing.veiled.roster_setup";
            case "godfather" -> "timing.veiled.start_conditional_night";
            case "assassin" -> "timing.veiled.once_per_game_night";
            case "imp", "shabaloth", "po", "greater_imp", "hydra" -> "timing.veiled.start_each_night_except_first";
            case "hostess" -> "timing.veiled.passive";
            case "taster", "innkeeper", "bodyguard" -> "timing.veiled.each_night";
            case "mourner" -> "timing.veiled.when_accomplice_executed";
            case "beloved" -> "timing.veiled.when_die";
            case "pardoner", "fearmonger" -> "timing.veiled.each_night_following_day";
            case "goblin" -> "timing.veiled.once_when_nominated";
            case "adder" -> "timing.veiled.each_night_following_night";
            case "general" -> "timing.veiled.deadline";
            case "lookout" -> "timing.veiled.once_per_game_night";
            case "hitman", "hunter", "devourer", "headsman", "reaper", "mimic", "tribunal", "marionettist", "tyrant" -> "timing.veiled.each_night_except_first";
            case "scythe" -> "timing.veiled.first_available_night_then_automatic";
            case "plaguebearer" -> "timing.veiled.configured_nights_from_holder_start";
            case "martyr", "demagogue" -> "timing.veiled.passive";
            case "provocateur" -> "timing.veiled.after_surviving_nomination";
            case "prosecutor" -> "timing.veiled.start_passive";
            case "turncoat" -> "timing.veiled.after_other_evil_execution";
            case "heretic" -> "timing.veiled.once_per_game_free_day";
            case "harbinger" -> "timing.veiled.each_night";
            default -> throw new IllegalArgumentException("Missing timing text for core role " + id);
        };

        String afterDeath = switch (id) {
            case "washerwoman", "librarian", "investigator", "chef" ->
                "role.veiled.common.after_death.starting_information_only";
            default -> "role.veiled." + id + ".after_death";
        };
        return RoleTextKeys.veiled(id, timing, afterDeath);
    }

    private static void villager(String id, RoleScores scores, String... abilities) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, text(id), Team.GOOD,
            RoleArchetype.VILLAGER, List.of(abilities), scores));
    }

    private static void constrainedVillager(String id, RoleScores scores, String ability,
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraint... constraints) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, text(id), Team.GOOD, RoleArchetype.VILLAGER, List.of(ability), scores).withSetupConstraints(constraints));
    }

    private static void constrainedVillager(String id, RoleScores scores, List<String> abilities,
            net.methanium.veiled.game.content.role.setup.RoleSetupConstraint... constraints) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, text(id), Team.GOOD, RoleArchetype.VILLAGER, abilities, scores).withSetupConstraints(constraints));
    }



    private static void burdener(String id, RoleScores scores, String... abilities) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, text(id), Team.GOOD,
            RoleArchetype.BURDENER, List.of(abilities), scores));
    }



    private static void accomplice(String id, RoleScores scores, String... abilities) {
        RoleRegistry.register(RoleDefinitions.unmodified(id, text(id), Team.BAD,
            RoleArchetype.ACCOMPLICE, List.of(abilities), scores));
    }

    private static void accomplice(String id, RoleScores scores, RosterModifier modifier) {
        register(id, RoleArchetype.ACCOMPLICE, Team.BAD, scores, List.of(), modifier,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(), List.of());
    }

    private static void accomplice(String id, RoleScores scores, List<String> abilities, RosterModifier modifier,
            List<RoleModifierBinding<VoteModifier>> votes, List<RoleModifierBinding<DeathInterceptor>> deaths,
            List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleSetupHook setup) {
        register(id, RoleArchetype.ACCOMPLICE, Team.BAD, scores, abilities, modifier, votes, deaths, registrations, immunities, setup,
            List.of(), List.of());
    }

    static void instigator(String id, RoleScores scores, String... abilities) {
        instigator(id, scores, RosterModifiers.NONE, List.of(), abilities);
    }

    static void instigatorWithoutStandardFinalThree(String id, RoleScores scores,
            List<RoleWinRule> winRules, String... abilities) {
        registerInstigator(id, scores, RosterModifiers.NONE, List.of(), winRules, List.of(), RoleSetupHooks.NONE, abilities);
    }

    static void instigator(String id, RoleScores scores, RoleSetupHook setup, String... abilities) {
        instigator(id, scores, RosterModifiers.NONE, List.of(), List.of(), List.of(), setup, abilities);
    }

    private static void instigator(String id, RoleScores scores, RosterModifier modifier,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements, String... abilities) {
        instigator(id, scores, modifier, replacements, List.of(), List.of(), RoleSetupHooks.NONE, abilities);
    }

    static void instigator(String id, RoleScores scores, RosterModifier modifier,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements,
            List<RoleWinRule> extraWinRules, List<WinSuppressionRule> suppressions, RoleSetupHook setup, String... abilities) {
        List<RoleWinRule> winRules = new ArrayList<>();
        winRules.add(StandardWinRules.BAD_FINAL_THREE);
        winRules.addAll(extraWinRules);
        registerInstigator(id, scores, modifier, replacements, winRules, suppressions, setup, abilities);
    }

    private static void registerInstigator(String id, RoleScores scores, RosterModifier modifier,
            List<RoleModifierBinding<net.methanium.veiled.game.mechanics.death.rules.LethalReplacementRule>> replacements,
            List<RoleWinRule> winRules, List<WinSuppressionRule> suppressions, RoleSetupHook setup, String... abilities) {
        List<String> all = new ArrayList<>();
        all.add("instigator_safe_claims");
        all.addAll(List.of(abilities));
        RoleRegistry.register(new RoleDefinition(id, text(id), Team.BAD, RoleArchetype.INSTIGATOR, all, modifier,
            List.of(), List.of(), List.of(), List.of(), scores, setup, winRules, suppressions)
            .withLethalReplacements(replacements));
    }

    private static void register(String id, RoleArchetype archetype, Team team, RoleScores scores, List<String> abilities,
            RosterModifier modifier, List<RoleModifierBinding<VoteModifier>> votes,
            List<RoleModifierBinding<DeathInterceptor>> deaths, List<RoleModifierBinding<RegistrationModifier>> registrations,
            List<RoleModifierBinding<LethalImmunityRule>> immunities, RoleSetupHook setup,
            List<RoleWinRule> extraWinRules, List<WinSuppressionRule> winSuppressions) {
        List<RoleWinRule> winRules = List.copyOf(extraWinRules);
        RoleRegistry.register(new RoleDefinition(id, text(id),
            team, archetype, abilities, modifier, votes, deaths, registrations, immunities, scores,
            setup, winRules, winSuppressions));
    }

    private static RoleSetupHook hydraSetup() {
        return new RoleSetupHook() {
            @Override
            public void initialSetup(GameSession session, GamePlayer player, RoleInstance role) {
                session.memory().set(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, player.id());
            }

            @Override
            public void onTransformInto(GameSession session, GamePlayer player, RoleInstance role) {
                session.memory().set(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, player.id());
            }
        };
    }
}
