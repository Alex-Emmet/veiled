package net.methanium.veiled.game.development;

import java.util.List;

import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;

public final class DevelopmentRoles {
    private static boolean initialized;
    private DevelopmentRoles() {}

    public static void initialize() {
        if (initialized) return;
        initialized = true;
        register("test_roster_modifier", RoleArchetype.VILLAGER, Team.GOOD, List.of(), RosterModifiers.EXTRA_VILLAGER, List.of());
        register("test_vote_dependent", RoleArchetype.VILLAGER, Team.GOOD, List.of("test_set_vote_target"), RosterModifiers.NONE,
            List.of(lock -> {
                var target = lock.voter().role().memory().get(DevelopmentMemoryKeys.VOTE_TARGET).orElse(null);
                if (target == null) return net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot.identity();
                return (input, context) -> input != net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState.YES
                    ? input
                    : context.baseVote(target) == net.methanium.veiled.game.mechanics.meeting.voting.state.BaseVoteState.YES
                        ? net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState.YES
                        : net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState.NO;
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
            net.methanium.veiled.game.content.role.roster.model.RosterModifier modifier, List<VoteModifier> voteModifiers) {
        RoleRegistry.register(new RoleDefinition(
            id,
            "role.veiled." + id + ".name",
            "role.veiled." + id + ".description",
            team,
            archetype,
            abilities,
            modifier, voteModifiers.stream().map(vote -> RoleModifierBinding.aliveOnly(id + "_vote", vote)).toList(), List.of(), List.of(), List.of(),
            new RoleScores(0, 1, RoleScores.MIMICRY_NOT_APPLICABLE), RoleSetupHooks.NONE,
            List.of(), List.of()
        ));
    }
}
