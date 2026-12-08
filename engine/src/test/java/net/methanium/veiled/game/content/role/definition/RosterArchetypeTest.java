package net.methanium.veiled.game.content.role.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.methanium.veiled.game.fixtures.TestSessionFactory;
import org.junit.jupiter.api.Test;

class RosterArchetypeTest {
    @Test
    void rosterSlotCanDifferFromTheMechanicalArchetype() {
        var mummer = TestSessionFactory.initializeCoreContent().role("mummer");
        var synthetic = RoleDefinition.builder("synthetic_role")
            .identity(new RoleIdentitySpec(RoleTextKeys.veiled("synthetic_role", ""), Team.NEUTRAL,
                RoleArchetype.NEUTRAL, RoleScores.UNSCORED, RoleArchetype.ACCOMPLICE))
            .build();

        assertEquals(RoleArchetype.BURDENER, mummer.archetype());
        assertEquals(RoleArchetype.VILLAGER, mummer.rosterArchetype());
        assertEquals(RoleArchetype.NEUTRAL, synthetic.archetype());
        assertEquals(RoleArchetype.ACCOMPLICE, synthetic.rosterArchetype());
        assertEquals(RoleArchetype.NEUTRAL, new RoleIdentitySpec(RoleTextKeys.veiled("synthetic_role", ""),
            Team.NEUTRAL, RoleArchetype.NEUTRAL, RoleScores.UNSCORED).rosterArchetype());
    }
}
