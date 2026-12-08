package net.methanium.veiled.game.knowledge.information.registration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;
import net.methanium.veiled.game.content.ContentRuleContributions;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleIdentitySpec;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.definition.RoleTextKeys;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import org.junit.jupiter.api.Test;

class RegistrationBaseRuleTest {
    @Test
    void mummerUsesTheApparentIdentityAndKeepsEffectiveTeamForTheActualDefinition() {
        var session = TestSessionFactory.createConfiguredRoles("soldier", "imp");
        var subject = session.players().getFirst();
        var actual = session.content().role("mummer");
        PlayerTestAccess.setRole(subject, new RoleInstance(actual));
        PlayerTestAccess.setTeamOverride(subject, Team.BAD);
        assertEquals(new RegistrationIdentity(actual.id(), Team.BAD, actual.archetype()),
            session.registration().resolve(null, subject.id()));

        var apparent = session.content().role("monk");
        subject.role().setApparentDefinition(apparent);
        assertEquals(new RegistrationIdentity(apparent.id(), apparent.team(), apparent.archetype()),
            session.registration().resolve(null, subject.id()));
    }

    @Test
    void bothGoonSlotsKeepTheirPublicIdentityWhileDudAndDead() {
        var session = TestSessionFactory.createConfiguredRoles("soldier", "imp");
        var subject = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new StatusApplication(subject.id(), subject.id(), CoreStatuses.DEVOURED, 1));
        subject.markDead();
        PlayerTestAccess.setTeamOverride(subject, Team.BAD);

        for (String id : new String[] {"goon", "goon_burdener"}) {
            PlayerTestAccess.setRole(subject, new RoleInstance(session.content().role(id)));
            assertEquals(new RegistrationIdentity("goon", Team.BAD, RoleArchetype.NEUTRAL),
                session.registration().resolve(null, subject.id()));
        }
    }

    @Test
    void customBaseWorksWithoutCoreCompositionAndKeepsPurposeSpecificOverrides() {
        var core = TestSessionFactory.initializeCoreContent();
        var role = RoleDefinition.builder("custom_registration")
            .identity(new RoleIdentitySpec(RoleTextKeys.veiled("custom_registration", ""), Team.GOOD,
                RoleArchetype.VILLAGER, RoleScores.UNSCORED))
            .build();
        var roles = new HashMap<>(core.roles());
        roles.put(role.id(), role);
        var catalogue = new ContentCatalog(roles, core.abilities(), core.presets());
        var base = new RegistrationIdentity("chef", Team.GOOD, RoleArchetype.VILLAGER);
        Map<String, RegistrationBaseRule> bases = new HashMap<>();
        bases.put(role.id(), context -> base);
        var contributions = new ContentRuleContributions(bases);
        bases.clear();
        assertThrows(IllegalArgumentException.class,
            () -> TestSessionFactory.withRuleContributions(catalogue,
                new ContentRuleContributions(Map.of("unknown", context -> base))));
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.fastConfig().build(),
            TestSessionFactory.withRuleContributions(catalogue, contributions), role.id(), "imp");
        var subject = session.players().getFirst().id();
        var observer = session.players().getLast().id();
        var override = new RegistrationIdentity("imp", Team.BAD, RoleArchetype.INSTIGATOR);
        session.ledger().recordFact(session.factContext(), new AppliedRegistrationOverride(observer, subject, "test",
            override, RegistrationPurpose.INFORMATION, session.round(), session.round(), 0, null));

        assertEquals(base, session.registration().beginQuery(observer, RegistrationPurpose.ABILITY_RULE).resolve(subject));
        assertEquals(override, session.registration().beginQuery(observer, RegistrationPurpose.INFORMATION).resolve(subject));
    }

}
