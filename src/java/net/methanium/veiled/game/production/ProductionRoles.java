package net.methanium.veiled.game.production;

import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.ability.AbilityExecutionMode;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathInterceptor;
import net.methanium.veiled.game.death.DeathInterception;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.LethalImmunityRule;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.information.registration.RegistrationModifier;
import net.methanium.veiled.game.meeting.VoteModifier;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleSetupHook;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifier;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.RoleWinRule;
import net.methanium.veiled.game.win.StandardWinRules;
import net.methanium.veiled.game.win.WinSuppressionRule;

public final class ProductionRoles {
    private static boolean initialized;

    private ProductionRoles() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;

        villager("washerwoman", "washerwoman_info");
        villager("librarian", "librarian_info");
        villager("investigator", "investigator_info");
        villager("chef", "chef_info");
        villager("empath", "empath_info");
        villager("fortune_teller", "fortune_teller_setup", "fortune_teller_info");
        villager("undertaker", "undertaker_info");
        villager("monk", "monk_protect");
        villager("ravenkeeper", "ravenkeeper_info");
        villager("virgin", "virgin_trigger");
        villager("slayer", "slayer_shot");
        villager("soldier", List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(soldierImmunity()), RoleSetupHooks.NONE);
        register("mayor", RoleArchetype.VILLAGER, Team.GOOD, List.of(), RosterModifiers.NONE, List.of(),
            List.of(mayorInterceptor()), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(StandardWinRules.MAYOR_NO_EXECUTION), List.of(StandardWinRules.MAYOR_FINAL_THREE_HOLD));
        villager("grandmother", List.of("grandmother_setup", "grandmother_death"), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
        villager("gambler", "gambler_guess");
        villager("gossip", "gossip_statement", "gossip_night_kill");
        villager("oracle", "oracle_info");
        villager("clockmaker", "clockmaker_info");
        villager("juggler", "juggler_guesses", "juggler_result");
        villager("sage", "sage_info");
        villager("town_crier", "town_crier_info");
        villager("flowergirl", "flowergirl_info");
        villager("dreamer", "dreamer_info");
        villager("coroner", "coroner_info");
        villager("artist", "artist_question");
        villager("savant", "savant_request");

        burdener("butler", List.of("butler_choose"), RosterModifiers.NONE, List.of(butlerVote()), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
        burdener("drunk", List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), drunkSetup());
        register("recluse", RoleArchetype.BURDENER, Team.GOOD, List.of(), RosterModifiers.NONE, List.of(), List.of(), List.of(recluseRegistration()), List.of(), RoleSetupHooks.NONE);
        register("saint", RoleArchetype.BURDENER, Team.GOOD, List.of(), RosterModifiers.NONE, List.of(),
            List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(StandardWinRules.SAINT_EXECUTED), List.of());
        burdener("moonchild", "moonchild_choice");
        burdener("tinker");

        accomplice("poisoner", "poisoner_poison");
        register("spy", RoleArchetype.ACCOMPLICE, Team.BAD, List.of("spy_grimoire"), RosterModifiers.NONE, List.of(), List.of(), List.of(spyRegistration()), List.of(), RoleSetupHooks.NONE);
        accomplice("scarlet_woman", "scarlet_woman_change");
        accomplice("baron", RosterModifiers.BARON);
        accomplice("godfather", List.of("godfather_info", "godfather_kill"), RosterModifiers.GODFATHER,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
        accomplice("assassin", "assassin_kill");
        accomplice("witch", "witch_curse", "witch_trigger");

        instigator("imp", "imp_kill", "imp_succession");
        instigator("shabaloth", "shabaloth_kill", "shabaloth_revival");
        instigator("po", "po_kill");
        instigator("greater_imp", "greater_imp_kill", "greater_imp_succession");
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
            if (replacement.isEmpty() || !context.session().random().chance(0.5)) return new DeathInterception.Unchanged(request);
            return new DeathInterception.Redirected(new DeathRequest(context.session().random().choose(replacement).id(),
                request.cause(), request.sources(), request.replaceable()));
        };
    }

    private static VoteModifier butlerVote() {
        return (voter, baseVote, context) -> {
            if (!baseVote || context.session() == null) return false;
            var master = context.session().player(voter).role().memory().get(ProductionMemoryKeys.BUTLER_MASTER);
            return master.map(id -> context.baseVotes().getOrDefault(id, false)).orElse(false);
        };
    }

    private static RoleSetupHook drunkSetup() {
        return (session, player, role) -> {
            List<RoleDefinition> possible = session.publicPreset().possibleRoleIds().stream()
                .map(RoleRegistry::get).filter(candidate -> candidate.archetype() == RoleArchetype.VILLAGER).toList();
            if (possible.isEmpty()) return;
            RoleDefinition apparent = session.random().choose(possible);
            role.setApparentDefinition(apparent);
            player.abilities().clear();
            for (String abilityId : apparent.abilityIds()) {
                AbilityInstance ability = new AbilityInstance(AbilityRegistry.get(abilityId));
                ability.setExecutionMode(AbilityExecutionMode.DUD);
                player.abilities().add(ability);
            }
        };
    }

    private static RegistrationModifier recluseRegistration() {
        return (context, current) -> switch (context.session().random().choose(List.of(0, 1, 2))) {
            case 0 -> current;
            case 1 -> new RegistrationIdentity("recluse", Team.BAD, RoleArchetype.ACCOMPLICE);
            default -> new RegistrationIdentity("recluse", Team.BAD, RoleArchetype.INSTIGATOR);
        };
    }

    private static RegistrationModifier spyRegistration() {
        return (context, current) -> context.session().random().chance(0.5)
            ? new RegistrationIdentity("spy", Team.GOOD, RoleArchetype.VILLAGER) : current;
    }

    private static void villager(String id, String... abilities) {
        villager(id, List.of(abilities), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
    }

    private static void villager(String id, List<String> abilities, RosterModifier modifier, List<VoteModifier> votes,
            List<DeathInterceptor> deaths, List<RegistrationModifier> registrations,
            List<LethalImmunityRule> immunities, RoleSetupHook setup) {
        register(id, RoleArchetype.VILLAGER, Team.GOOD, abilities, modifier, votes, deaths, registrations, immunities, setup);
    }

    private static void burdener(String id, String... abilities) {
        burdener(id, List.of(abilities), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
    }

    private static void burdener(String id, List<String> abilities, RosterModifier modifier, List<VoteModifier> votes,
            List<DeathInterceptor> deaths, List<RegistrationModifier> registrations,
            List<LethalImmunityRule> immunities, RoleSetupHook setup) {
        register(id, RoleArchetype.BURDENER, Team.GOOD, abilities, modifier, votes, deaths, registrations, immunities, setup);
    }

    private static void accomplice(String id, String... abilities) {
        register(id, RoleArchetype.ACCOMPLICE, Team.BAD, List.of(abilities), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
    }

    private static void accomplice(String id, RosterModifier modifier) {
        register(id, RoleArchetype.ACCOMPLICE, Team.BAD, List.of(), modifier, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
    }

    private static void accomplice(String id, List<String> abilities, RosterModifier modifier, List<VoteModifier> votes,
            List<DeathInterceptor> deaths, List<RegistrationModifier> registrations,
            List<LethalImmunityRule> immunities, RoleSetupHook setup) {
        register(id, RoleArchetype.ACCOMPLICE, Team.BAD, abilities, modifier, votes, deaths, registrations, immunities, setup);
    }

    private static void instigator(String id, String... abilities) {
        register(id, RoleArchetype.INSTIGATOR, Team.BAD, List.of(abilities), RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE);
    }

    private static void register(String id, RoleArchetype archetype, Team team, List<String> abilities,
            RosterModifier modifier, List<VoteModifier> votes, List<DeathInterceptor> deaths,
            List<RegistrationModifier> registrations, List<LethalImmunityRule> immunities, RoleSetupHook setup) {
        register(id, archetype, team, abilities, modifier, votes, deaths, registrations, immunities, setup,
            List.of(), List.of());
    }

    private static void register(String id, RoleArchetype archetype, Team team, List<String> abilities,
            RosterModifier modifier, List<VoteModifier> votes, List<DeathInterceptor> deaths,
            List<RegistrationModifier> registrations, List<LethalImmunityRule> immunities, RoleSetupHook setup,
            List<RoleWinRule> extraWinRules, List<WinSuppressionRule> winSuppressions) {
        List<RoleWinRule> winRules = new java.util.ArrayList<>(StandardWinRules.standardFor(team));
        winRules.addAll(extraWinRules);
        RoleRegistry.register(new RoleDefinition("" + id, "role.veiled." + id,
            "role.veiled." + id + ".description", team, archetype, abilities, modifier,
            votes, deaths, registrations, immunities, setup, winRules, winSuppressions));
    }
}
