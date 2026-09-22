package net.methanium.veiled.game.development;

import java.util.List;

import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleCatalog;
import net.methanium.veiled.game.role.RoleModifierBinding;
import net.methanium.veiled.game.role.RoleScores;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.meeting.VoteModifier;
import net.methanium.veiled.game.meeting.VoteResolutionContext;
import net.methanium.veiled.game.win.StandardWinRules;

public final class DevelopmentRoles {
    private static boolean initialized;
    private DevelopmentRoles() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        register("test_villager_a", RoleArchetype.VILLAGER, Team.GOOD, List.of("test_investigate"));
        register("test_villager_b", RoleArchetype.VILLAGER, Team.GOOD, List.of("test_protect"));
        register("test_villager_c", RoleArchetype.VILLAGER, Team.GOOD, List.of("test_morning_knowledge"));
        register("test_villager_d", RoleArchetype.VILLAGER, Team.GOOD, List.of());
        register("test_villager_e", RoleArchetype.VILLAGER, Team.GOOD, List.of());
        register("test_villager_f", RoleArchetype.VILLAGER, Team.GOOD, List.of());
        register("test_roster_modifier", RoleArchetype.VILLAGER, Team.GOOD, List.of(), RosterModifiers.EXTRA_VILLAGER, List.of());
        register("test_vote_dependent", RoleArchetype.VILLAGER, Team.GOOD, List.of("test_set_vote_target"), RosterModifiers.NONE,
            List.of((voter, baseVote, context) -> {
                if (context.session() == null) return baseVote;
                var target = context.session().player(voter).role().memory().get(DevelopmentMemoryKeys.VOTE_TARGET).orElse(null);
                return baseVote && target != null && context.baseVotes().getOrDefault(target, false);
            }));
        register("test_burdener", RoleArchetype.BURDENER, Team.GOOD, List.of());
        register("test_accomplice", RoleArchetype.ACCOMPLICE, Team.BAD, List.of("test_poison"));
        register("test_instigator_a", RoleArchetype.INSTIGATOR, Team.BAD, List.of("test_kill", "test_start_claims"));
        register("test_instigator_b", RoleArchetype.INSTIGATOR, Team.BAD, List.of("test_kill", "test_start_claims"));
    }

    private static void register(
        String id,
        RoleArchetype archetype,
        Team team,
        List<String> abilities
    ) {
        register(id, archetype, team, abilities, RosterModifiers.NONE, List.of());
    }

    private static void register(String id, RoleArchetype archetype, Team team, List<String> abilities,
            net.methanium.veiled.game.role.RosterModifier modifier, List<VoteModifier> voteModifiers) {
        RoleRegistry.register(new RoleDefinition(
            id,
            "role.veiled." + id + ".name",
            "role.veiled." + id + ".description",
            team,
            archetype,
            abilities,
            modifier, voteModifiers.stream().map(RoleModifierBinding::aliveOnly).toList(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleCatalog.DEVELOPMENT, RoleSetupHooks.NONE,
            StandardWinRules.standardFor(team), List.of()
        ));
    }
}
