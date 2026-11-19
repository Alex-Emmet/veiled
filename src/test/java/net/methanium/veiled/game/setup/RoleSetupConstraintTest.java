package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class RoleSetupConstraintTest {
    @Test
    void sageNeedsTwoOtherSubjectsButDoesNotNeedAnAlternativePair() {
        CoreContent.initialize();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());
        var pool = Set.of("sage", "chef", "imp", "monk", "soldier");
        assertTrue(planner.findIncluding(new RosterConfiguration(new RosterCounts(1, 0, 0, 1), pool), 2, "sage").isEmpty());
        assertTrue(planner.findIncluding(new RosterConfiguration(new RosterCounts(2, 0, 0, 1), pool), 3, "sage").isPresent());
    }

    @Test
    void startingSubjectsNeedOnlyThePlayersRequiredForTruth() {
        for (var roles : List.of(List.of("steward", "monk"), List.of("knight", "monk", "chef"),
                List.of("noble", "monk", "chef", "imp"))) {
            var session = ExpandedRoleTestSupport.session(roles.toArray(String[]::new));
            var role = session.players().getFirst().role().definition();
            var context = new RoleSetupConstraintContext(role, session.rosterConfiguration(), session.roster(), session.content());
            assertTrue(role.setupConstraints().stream().allMatch(constraint -> constraint.validate(context).isEmpty()), role.id());
            var result = ExpandedRoleTestSupport.resolve(session, 0, role.id() + "_info",
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget());
            assertEquals(1, result.effects().observations().size(), role.id());
        }
    }

    @Test
    void plannerNeverSelectsStartingRolesWithoutGuaranteedSubjects() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        for (String role : List.of("steward", "knight", "noble")) {
            var configuration = new RosterConfiguration(new RosterCounts(1, 0, 0, 2),
                Set.of(role, "imp", "po", "chef", "monk", "soldier"));
            assertTrue(planner.findIncluding(configuration, 3, role).isEmpty(), role);
            var plan = planner.findAny(configuration, 3).orElseThrow();
            assertFalse(plan.selectedRoles().stream().anyMatch(selected -> selected.id().equals(role)), role);
            assertTrue(RosterPreflight.validate(configuration, new RoleRoster(java.util.Map.of(), plan.selectedRoles(), plan.actualCounts()), content).isEmpty());
        }
        for (String role : List.of("noble", "shugenja")) {
            var configuration = new RosterConfiguration(new RosterCounts(4, 0, 0, 0),
                Set.of(role, "chef", "monk", "soldier", "slayer"));
            assertTrue(planner.findIncluding(configuration, 4, role).isEmpty(), role);
        }
    }

    @Test
    void setupConstraintsAccountForEveryAllowedStartingRegistration() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var noble = new RosterConfiguration(new RosterCounts(2, 1, 1, 0), Set.of("noble", "monk", "recluse", "spy"));
        assertTrue(planner.findIncluding(noble, 4, "noble").isEmpty());
        var knight = new RosterConfiguration(new RosterCounts(3, 0, 1, 0), Set.of("knight", "monk", "chef", "spy"));
        assertTrue(planner.findIncluding(knight, 4, "knight").isPresent());
    }

    @Test
    void drunkCannotBorrowAnUnsafeStartingRole() {
        var session = ExpandedRoleTestSupport.session("drunk", "monk", "imp", "poisoner");
        var actual = session.content().role("drunk");
        var context = new RoleSetupConstraintContext(actual, session.rosterConfiguration(), session.roster(), session.content());
        assertFalse(RoleSetupConstraints.canAppearAs(context, session.content().role("noble")));
        assertTrue(RoleSetupConstraints.canAppearAs(context, session.content().role("steward")));
        for (int attempt = 0; attempt < 30; attempt++) {
            actual.setupHook().initialSetup(session, session.players().getFirst(), session.players().getFirst().role());
            assertTrue(RoleSetupConstraints.canAppearAs(context, session.players().getFirst().role().apparentDefinition()));
        }
    }

    @Test
    void prosecutorRequiresANonEvilStartingTarget() {
        CoreContent.initialize();
        var planner = new RosterPlanner(ContentCatalog.fromRegistries());
        var evilOnly = new RosterConfiguration(new RosterCounts(0, 0, 1, 1), Set.of("prosecutor", "imp", "po"));
        assertTrue(planner.findIncluding(evilOnly, 2, "prosecutor").isEmpty());

        var withGood = new RosterConfiguration(new RosterCounts(2, 0, 1, 0), Set.of("prosecutor", "monk", "soldier", "chef"));
        assertTrue(planner.findIncluding(withGood, 3, "prosecutor").isPresent());
    }
}
