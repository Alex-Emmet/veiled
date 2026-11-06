package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleFamilies;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterSampler;
import net.methanium.veiled.game.role.RoleSamplingIdentity;

class RosterSamplerTest {
    @BeforeEach
    void initializeRoles() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void samplesUniformlyAcrossSmallSetOfLegalRosters() {
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(1, 0, 0, 1),
            Set.of("imp", "washerwoman", "chef", "monk"));
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.role.RosterPlanner(content));
        var random = new Random(41);
        var observed = new java.util.HashMap<String, Integer>();
        int trials = 6_000;

        for (int i = 0; i < trials; i++) {
            var roster = sampler.sample(configuration, 2, List.of(),
                net.methanium.veiled.game.role.RosterSamplingRules.unrestricted(), random);
            String villager = roster.selectedRoles().stream().map(role -> role.id())
                .filter(id -> !id.equals("imp")).findFirst().orElseThrow();
            observed.merge(villager, 1, Integer::sum);
            assertTrue(net.methanium.veiled.game.role.RosterPreflight.validate(configuration,
                new net.methanium.veiled.game.role.RoleRoster(java.util.Map.of(), roster.selectedRoles(), roster.actualCounts()),
                content).isEmpty());
        }

        for (String roleId : List.of("washerwoman", "chef", "monk")) {
            double expected = trials / 3.0;
            double sigma = Math.sqrt(trials * (1.0 / 3.0) * (2.0 / 3.0));
            assertTrue(Math.abs(observed.getOrDefault(roleId, 0) - expected) <= 6 * sigma,
                roleId + " frequency was " + observed.getOrDefault(roleId, 0));
        }
    }

    @Test
    void familyVariantsShareOneSamplingIdentity() {
        assertEquals("goon", RoleSamplingIdentity.of("goon_burdener"));
        assertEquals("potential_man", RoleSamplingIdentity.of("potential_man_accomplice"));
        assertEquals(2, RoleFamilies.GOON.size());
    }

    @Test
    void forcingGoonRequiresItsIdentityButAllowsEitherSlotVariant() {
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(1, 1, 0, 0),
            Set.of("goon", "soldier", "saint"));
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.role.RosterPlanner(content));
        var slots = new java.util.HashSet<net.methanium.veiled.game.role.RoleArchetype>();
        for (int seed = 0; seed < 100; seed++) {
            var roster = sampler.sample(configuration, 2, List.of(content.role("goon")),
                net.methanium.veiled.game.role.RosterSamplingRules.unrestricted(), new Random(seed));
            var goon = roster.selectedRoles().stream().filter(role -> RoleFamilies.GOON.contains(role.id()))
                .findFirst().orElseThrow();
            slots.add(goon.rosterArchetype());
        }
        assertEquals(Set.of(net.methanium.veiled.game.role.RoleArchetype.VILLAGER,
            net.methanium.veiled.game.role.RoleArchetype.BURDENER), slots);
    }

    @Test
    void calibrationReportsMarginalsForTheEffectiveRosterRules() {
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(1, 0, 0, 1),
            Set.of("imp", "washerwoman", "chef", "monk"));
        var planner = new net.methanium.veiled.game.role.RosterPlanner(content);
        var sampler = new RosterSampler(content, planner);
        var result = sampler.calibrate(configuration, 2, List.of(),
            net.methanium.veiled.game.role.RosterSamplingRules.unrestricted());

        assertTrue(Double.isFinite(result.maximumDifference()));
        for (String role : List.of("washerwoman", "chef", "monk")) {
            assertTrue(Math.abs(result.probabilities().get(role) - 1.0 / 3.0) < 0.12,
                role + " probability was " + result.probabilities().get(role));
        }
    }

    @Test
    void nearImpossibleConstraintsStopAtTheExactSearchBudget() {
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(5, 0, 0, 1),
            TestSessionFactory.allRoleIds());
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.role.RosterPlanner(content));

        var failure = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> sampler.sample(configuration, 6, List.of(),
                new net.methanium.veiled.game.role.RosterSamplingRules(roster -> false, "reject-all"), new Random(7)));

        assertTrue(failure.getMessage().contains("work budget"));
    }
}
