package net.methanium.veiled.game.setup;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.game.content.ContentCatalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleFamilies;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.calibration.RosterSampler;
import net.methanium.veiled.game.content.role.roster.calibration.RosterCalibrationCache;
import net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.infrastructure.roster.FileExactRosterStore;
import net.methanium.veiled.game.content.role.definition.RoleSamplingIdentity;

class RosterSamplerTest {
    private static final RosterConfiguration THREE_VILLAGERS = new RosterConfiguration(new RosterCounts(1, 0, 0, 1),
            Set.of("imp", "washerwoman", "chef", "monk"));

    @BeforeEach
    void initializeRoles() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    @Tag("exhaustive")
    void samplesUniformlyAcrossSmallSetOfLegalRosters() {
        var content = ContentCatalog.fromRegistries();
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content));
        var random = new Random(41);
        var observed = new java.util.HashMap<String, Integer>();
        int trials = 6_000;

        for (int i = 0; i < trials; i++) {
            var roster = sampler.sample(THREE_VILLAGERS, 2, List.of(),
                net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules.unrestricted(), random);
            String villager = roster.selectedRoles().stream().map(role -> role.id())
                .filter(id -> !id.equals("imp")).findFirst().orElseThrow();
            observed.merge(villager, 1, Integer::sum);
            assertTrue(net.methanium.veiled.game.content.role.roster.search.RosterPreflight.validate(THREE_VILLAGERS,
                new net.methanium.veiled.game.content.role.roster.model.RoleRoster(java.util.Map.of(), roster.selectedRoles(), roster.actualCounts()),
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
    void forcingGoonRequiresItsIdentityInANeutralSlot() {
        var content = ContentCatalog.fromRegistries();
        var configuration = new RosterConfiguration(new RosterCounts(1, 0, 0, 0, 1),
            Set.of("goon", "soldier", "saint"));
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content));
        var slots = new java.util.HashSet<net.methanium.veiled.game.content.role.definition.RoleArchetype>();
        for (int seed = 0; seed < 100; seed++) {
            var roster = sampler.sample(configuration, 2, List.of(content.role("goon")),
                net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules.unrestricted(), new Random(seed));
            var goon = roster.selectedRoles().stream().filter(role -> RoleFamilies.GOON.contains(role.id()))
                .findFirst().orElseThrow();
            slots.add(goon.rosterArchetype());
        }
        assertEquals(Set.of(net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL), slots);
    }

    @Test
    void calibrationReportsMarginalsForTheEffectiveRosterRules() {
        var content = ContentCatalog.fromRegistries();
        var planner = new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content);
        var sampler = new RosterSampler(content, planner);
        var result = sampler.calibrate(THREE_VILLAGERS, 2, List.of(),
            net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules.unrestricted());

        assertTrue(Double.isFinite(result.maximumDifference()));
        for (String role : List.of("washerwoman", "chef", "monk")) {
            assertTrue(Math.abs(result.probabilities().get(role) - 1.0 / 3.0) < 0.12,
                role + " probability was " + result.probabilities().get(role));
        }
    }

    @Tag("exhaustive")
    @Test
    void spilledFallbackSelectsTheSameRosterAndDrawsAsResidentFallback() {
        var content = ContentCatalog.fromRegistries();
        var resident = new RosterSampler(content, new RosterPlanner(content));
        var spill = new RosterSampler(content, new RosterPlanner(content), new RosterCalibrationCache(content, 64),
            () -> {}, () -> new FileExactRosterStore(() -> {}));

        for (int seed = 0; seed < 8; seed++) {
            var expectedRandom = new Random(seed);
            var actualRandom = new Random(seed);
            var expected = resident.sample(THREE_VILLAGERS, 2, List.of(), rejectProposals(), expectedRandom);
            var actual = spill.sample(THREE_VILLAGERS, 2, List.of(), rejectProposals(), actualRandom);

            assertEquals(expected, actual);
            assertEquals(expectedRandom.nextLong(), actualRandom.nextLong());
        }
        assertEquals(8, resident.diagnostics().exactFallbacks());
        assertEquals(8, spill.diagnostics().exactFallbacks());
    }

    private static RosterSamplingRules rejectProposals() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        return new RosterSamplingRules(ignored -> calls.getAndIncrement() >= 10_000, "");
    }

    @Tag("exhaustive")
    @Test
    void exhaustiveFallbackCanRejectAConstraintAfterTheFormerWorkLimit() {
        var content = ContentCatalog.fromRegistries();
        var pool = new java.util.HashSet<>(content.allRoles().stream()
            .filter(role -> role.rosterArchetype() == net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER
                && !role.rosterModifier().changesRoster() && role.setupConstraints().isEmpty())
            .map(role -> role.id()).sorted().limit(20).toList());
        pool.add("imp");
        var configuration = new RosterConfiguration(new RosterCounts(5, 0, 0, 1), pool);
        var sampler = new RosterSampler(content, new net.methanium.veiled.game.content.role.roster.search.RosterPlanner(content));

        var failure = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> sampler.sample(configuration, 6, List.of(),
                new net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules(roster -> false, "reject-all"), new Random(7)));

        assertEquals("Match constraints reject every legal roster.", failure.getMessage());
        assertEquals(1, sampler.diagnostics().exactFallbacks());
    }
}
