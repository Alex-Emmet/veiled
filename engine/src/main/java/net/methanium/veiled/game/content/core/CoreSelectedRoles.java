package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.core.roles.policies.BorrowableAbilities;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

public final class CoreSelectedRoles {
    public static final Set<String> ROLE_IDS = Set.of("snake_charmer", "lunatic", "groundskeeper", "apprentice", "heir",
        "tribunal", "marionettist", "tyrant", "vendetta", "grave_robber", "misdirector", "collector", "pariah", "grudge",
        "scapegoat", "councillor", "vigilant", "registrar", "tracker");
    private CoreSelectedRoles() {}

    public static void initialize() {
        RoleRegistry.register(definition("snake_charmer", Team.GOOD, RoleArchetype.VILLAGER,
            List.of("snake_charmer_choose"), RoleSetupHooks.NONE)
            .withPublicExpansions(new PublicRoleExpansion(PublicRoleExpansion.PrerequisiteScope.CONFIGURED,
                Set.of("lunatic"), Set.of(), Set.of(RoleArchetype.INSTIGATOR)))
            .withSetupConstraints(RoleSetupConstraints.otherRole("an Instigator", role -> role.archetype() == RoleArchetype.INSTIGATOR)));
        RoleRegistry.register(definition("lunatic", Team.GOOD, RoleArchetype.BURDENER, List.of(), new RoleSetupHook() {
            @Override public void initialSetup(GameSession session, GamePlayer player, RoleInstance role) { present(session, player); }
            @Override public void onTransformInto(GameSession session, GamePlayer player, RoleInstance role) { present(session, player); }
            private void present(GameSession session, GamePlayer player) {
                var pool = session.possibleRoleIds().stream().sorted().map(session.content()::role)
                    .filter(candidate -> candidate.archetype() == RoleArchetype.INSTIGATOR)
                    .filter(candidate -> net.methanium.veiled.game.content.role.apparent.ApparentRoleProfiles.supports(candidate.id())).toList();
                if (pool.isEmpty()) throw new IllegalArgumentException("Lunatic requires a supported apparent Instigator");
                session.selectedRoles().presentLunatic(player, session.random().choose(pool).id());
            }
        }).withSetupConstraints(RoleSetupConstraints.otherRole("an Instigator identity", role -> role.archetype() == RoleArchetype.INSTIGATOR)));
        simple("groundskeeper", Team.GOOD, RoleArchetype.VILLAGER, "groundskeeper_info");
        simple("apprentice", Team.NEUTRAL, RoleArchetype.NEUTRAL, "apprentice_choose");
        simple("heir", Team.NEUTRAL, RoleArchetype.NEUTRAL, "heir_patron", "heir_inherit");
        CoreRoles.instigator("tribunal", new RoleScores(2, 3, -1), "tribunal_kill");
        CoreRoles.instigator("marionettist", new RoleScores(3, 3, -1), "marionettist_kill");
        CoreRoles.instigator("tyrant", new RoleScores(2, 3, -1), "tyrant_kill");
        simple("vendetta", Team.BAD, RoleArchetype.ACCOMPLICE, "vendetta_retaliation");
        register("grave_robber", Team.BAD, RoleArchetype.ACCOMPLICE, "grave_robber_choose", RoleSetupHooks.NONE,
            RoleSetupConstraints.otherRole("a Villager with a supported night ability", role -> role.archetype() == RoleArchetype.VILLAGER
                && role.abilityIds().stream().anyMatch(BorrowableAbilities.IDS::contains)));
        simple("misdirector", Team.BAD, RoleArchetype.ACCOMPLICE, "misdirector_redirect");
        simple("collector", Team.BAD, RoleArchetype.ACCOMPLICE, "collector_copy");
        simple("pariah", Team.GOOD, RoleArchetype.BURDENER, "pariah_nomination");
        simple("grudge", Team.GOOD, RoleArchetype.BURDENER, "grudge_nomination");
        simple("scapegoat", Team.GOOD, RoleArchetype.BURDENER);
        simple("councillor", Team.GOOD, RoleArchetype.VILLAGER, "councillor_veto");
        simple("vigilant", Team.GOOD, RoleArchetype.VILLAGER, "vigilant_guard");
        simple("registrar", Team.GOOD, RoleArchetype.VILLAGER, "registrar_info");
        simple("tracker", Team.GOOD, RoleArchetype.VILLAGER, "tracker_info");
    }

    private static void simple(String id, Team team, RoleArchetype archetype, String... abilities) {
        RoleRegistry.register(definition(id, team, archetype, List.of(abilities), RoleSetupHooks.NONE));
    }

    private static void register(String id, Team team, RoleArchetype archetype, String ability, RoleSetupHook setup, RoleSetupConstraint constraint) {
        RoleRegistry.register(definition(id, team, archetype, List.of(ability), setup).withSetupConstraints(constraint));
    }

    private static RoleDefinition definition(String id, Team team, RoleArchetype archetype, List<String> abilities, RoleSetupHook setup) {
        return RoleDefinition.builder(id)
            .identity(new net.methanium.veiled.game.content.role.definition.RoleIdentitySpec(
                RoleTextKeys.veiled(id, "role.veiled." + id + ".timing"), team, archetype,
                new RoleScores(2, team == Team.NEUTRAL ? 2 : 3, 2)))
            .abilities(abilities)
            .setup(new net.methanium.veiled.game.content.role.definition.RoleSetupSpec(RosterModifiers.NONE, setup, List.of()))
            .build();
    }
}
