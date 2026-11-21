package net.methanium.veiled.game.content.role.synergy;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoleSynergyValidatorTest {
    private ContentCatalog content;
    private RosterPlanner planner;
    private RoleSynergyValidator validator;

    @BeforeEach void setup() {
        content = net.methanium.veiled.game.fixtures.TestSessionFactory.initializeCoreContent();
        planner = new RosterPlanner(content);
        validator = new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner));
    }

    @Test void distinguishesGuaranteedPossibleAndCompatibleRosters() {
        var general = configuration("sage", "general");
        assertIssue(general, "sage", "no_instigator_night_kill", SynergyCertainty.GUARANTEED, RoleSynergyKind.UNUSABLE);
        var mixed = configuration("sage", "general", "imp");
        assertIssue(mixed, "sage", "no_instigator_night_kill", SynergyCertainty.POSSIBLE, RoleSynergyKind.UNUSABLE);
        for (var role : content.roles().values()) {
            if (role.rosterArchetype() != net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR
                    || !RoleCapabilities.has(role, content, RoleCapability.INSTIGATOR_NIGHT_KILL)) continue;
            String producer = role.id();
            var config = configuration("sage", producer);
            if (producer.equals("fang_gu")) {
                var pool = new HashSet<>(config.possibleRoleIds());
                pool.add("butler");
                config = new RosterConfiguration(config.publicCounts(), pool);
            }
            var feasibility = new RosterConfigurationValidator(content, planner).validate(config, 4);
            assertTrue(feasibility.valid(), producer + ": " + feasibility.issues());
            assertFalse(validator.analyze(config, 4).stream().anyMatch(issue -> issue.roleId().equals("sage")), producer);
        }
    }

    @Test void nightKillDiagnosticsUseTheCatalogueForEveryRole() {
        var config = new RosterConfiguration(new RosterCounts(2, 0, 1, 1), content.roles().keySet());
        var context = new RoleSynergyContext(content, config, null);
        var rules = RoleSynergyRules.forContext(context).stream()
            .filter(rule -> rule.mechanicId().equals("no_instigator_night_kill")).toList();
        assertFalse(rules.isEmpty());
        for (var role : content.roles().values()) {
            boolean canAttack = RoleCapabilities.has(role, content, RoleCapability.INSTIGATOR_NIGHT_KILL);
            for (var rule : rules) {
                assertEquals(canAttack, rule.producerRoleIds().contains(role.id()), role.id());
            }
        }
    }

    @Test void potentialManCanSupplyTheAttackCapabilityBesideGeneral() {
        assertTrue(RoleCapabilities.has(content.role("potential_man_accomplice"), content,
            RoleCapability.INSTIGATOR_NIGHT_KILL));
        var config = new RosterConfiguration(new RosterCounts(2, 1, 1, 1),
            Set.of("sage", "soldier", "chef", "monk", "empath", "saint", "poisoner", "potential_man_accomplice", "general"));
        var feasibility = new RosterConfigurationValidator(content, planner).validate(config, 5);
        assertTrue(feasibility.valid(), feasibility.issues().toString());
        assertTrue(validator.analyze(config, 5).stream().anyMatch(issue ->
            issue.roleId().equals("sage") && issue.mechanicId().equals("no_instigator_night_kill")
                && issue.certainty() == SynergyCertainty.POSSIBLE));

        var plan = planner.findWithForcedRoles(config, 5,
            List.of(content.role("sage"), content.role("potential_man_accomplice"))).orElseThrow();
        var roster = new RoleRoster(Map.of(), plan.selectedRoles(), plan.actualCounts());
        assertFalse(validator.analyzeSelected(roster, config, null).stream().anyMatch(issue ->
            issue.roleId().equals("sage") && issue.mechanicId().equals("no_instigator_night_kill")));
    }

    @Test void retainsIndependentMayorAndGrandmotherMechanics() {
        for (String role : List.of("mayor", "grandmother")) {
            var config = configuration(role, "general");
            var definition = content.role(role);
            assertIssue(config, role, "no_instigator_night_kill", SynergyCertainty.GUARANTEED, RoleSynergyKind.PARTIALLY_IMPAIRED);
            assertSame(definition, content.role(role));
        }
        assertTrue(content.role("mayor").winRules().stream().anyMatch(rule -> rule.id().equals("mayor_no_execution")));
        assertTrue(content.role("mayor").winSuppressions().stream().anyMatch(rule -> rule.id().equals("mayor_final_three_hold")));
    }

    @Test void nonAttackInstigatorsDoNotSupplyNightKillEvents() {
        for (String instigator : List.of("general", "devourer", "plaguebearer"))
            assertIssue(configuration("soldier", instigator), "soldier", "no_instigator_night_kill",
                SynergyCertainty.GUARANTEED, RoleSynergyKind.UNUSABLE);
    }

    @Test void enabledProducersMustCoexistWithTheAffectedRoleInACompleteLegalRoster() {
        var config = configuration("sage", "general", "imp");
        for (String required : List.of("general", "imp")) {
            var roles = new java.util.HashMap<>(content.roles());
            roles.put("sage", content.role("sage").withSetupConstraints(
                RoleSetupConstraints.otherRole(required, role -> role.id().equals(required))));
            var constrained = new ContentCatalog(roles, content.abilities(), content.presets());
            var constrainedPlanner = new RosterPlanner(constrained);
            var constrainedValidator = new RoleSynergyValidator(constrainedPlanner,
                new RoleSynergyQueries(constrained, constrainedPlanner));
            assertTrue(new RosterConfigurationValidator(constrained, constrainedPlanner).validate(config, 4).valid());
            assertTrue(constrainedPlanner.findIncluding(config, 4, "imp").isPresent());
            assertTrue(constrainedPlanner.findIncluding(config, 4, "general").isPresent());
            var sage = constrainedValidator.analyze(config, 4).stream().filter(issue -> issue.roleId().equals("sage")).toList();
            if (required.equals("general")) {
                assertEquals(1, sage.size());
                assertEquals(SynergyCertainty.GUARANTEED, sage.getFirst().certainty());
            } else assertTrue(sage.isEmpty());
        }
    }

    @Test void exorcistUsesActiveActionsAndResolvedPlagueInterval() {
        for (String instigator : List.of("general", "hydra")) {
            var config = configuration("exorcist", instigator);
            var issues = validator.analyze(config, 4, rules(config));
            assertTrue(issues.stream().anyMatch(issue -> issue.roleId().equals("exorcist")
                && issue.mechanicId().equals("no_suppressible_instigator_action")));
        }
        for (String instigator : List.of("devourer", "imp", "hitman", "scythe")) {
            var config = configuration("exorcist", instigator);
            assertFalse(validator.analyze(config, 4, rules(config)).stream().anyMatch(issue -> issue.roleId().equals("exorcist")));
        }
        var plague = configuration("exorcist", "plaguebearer");
        var values = new java.util.HashMap<>(rules(plague).values());
        values.put(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id(), 0);
        assertTrue(validator.analyze(plague, 4, new RoleRuleValues(values)).stream().anyMatch(issue -> issue.roleId().equals("exorcist")));
        values.put(CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL.id(), 2);
        assertFalse(validator.analyze(plague, 4, new RoleRuleValues(values)).stream().anyMatch(issue -> issue.roleId().equals("exorcist")));
    }

    @Test void privateAnalysisUsesAllSelectedInstigatorsWithoutChangingPublicAnalysis() {
        var base = configuration("sage", "general", "imp");
        var config = new RosterConfiguration(new RosterCounts(2, 0, 0, 2), base.possibleRoleIds());
        var before = validator.analyze(config, 4);
        assertTrue(before.stream().noneMatch(issue -> issue.roleId().equals("sage")));
        var plan = planner.findWithForcedRoles(config, 4, List.of(content.role("sage"), content.role("general"), content.role("imp"))).orElseThrow();
        var selected = new RoleRoster(Map.of(), plan.selectedRoles(), plan.actualCounts());
        assertTrue(RosterPreflight.validate(config, selected, content).isEmpty());
        assertTrue(validator.analyzeSelected(selected, config, rules(config)).stream().noneMatch(issue -> issue.roleId().equals("sage")));
        assertEquals(before, validator.analyze(config, 4));
    }

    @Test void modifierWitnessesRespectTheOriginalPoolAndSafeClaims() {
        var pool = new HashSet<>(configuration("sage", "general", "imp").possibleRoleIds());
        pool.addAll(Set.of("baron", "poisoner", "saint", "butler"));
        var config = new RosterConfiguration(new RosterCounts(3, 0, 1, 1), pool);
        var issues = validator.analyze(config, 5);
        assertTrue(issues.stream().anyMatch(issue -> issue.roleId().equals("sage") && issue.certainty() == SynergyCertainty.POSSIBLE));
        for (String instigator : List.of("general", "imp")) {
            var plan = planner.findWithForcedRoles(config, 5,
                List.of(content.role("sage"), content.role("baron"), content.role(instigator))).orElseThrow();
            assertTrue(RosterPreflight.validate(config, new RoleRoster(Map.of(), plan.selectedRoles(), plan.actualCounts()), content).isEmpty());
            assertEquals(2, plan.actualCounts().burdeners());
        }
    }

    @Test void thresholdsOnlyApplyToLegallySelectableRoles() {
        var pool = new HashSet<>(configuration("sage", "imp").possibleRoleIds());
        pool.addAll(Set.of("scarlet_woman", "witch", "zealot"));
        var four = new RosterConfiguration(new RosterCounts(1, 1, 1, 1), pool);
        var issues = validator.analyze(four, 4);
        assertTrue(issues.stream().anyMatch(issue -> issue.roleId().equals("scarlet_woman")
            && issue.arguments().equals(List.of("scarlet_woman", "6"))));
        assertTrue(issues.stream().anyMatch(issue -> issue.roleId().equals("zealot") && issue.mechanicId().equals("minimum_players")));
        assertFalse(issues.stream().anyMatch(issue -> issue.roleId().equals("witch") && issue.mechanicId().equals("minimum_players")));
        var three = new RosterConfiguration(new RosterCounts(1, 0, 1, 1), pool);
        assertTrue(validator.analyze(three, 3).stream().anyMatch(issue -> issue.roleId().equals("witch")
            && issue.mechanicId().equals("minimum_players")));
        pool.addAll(Set.of("monk", "soldier", "empath", "saint"));
        for (int count : List.of(5, 6)) {
            var config = new RosterConfiguration(new RosterCounts(count - 3, 1, 1, 1), pool);
            assertTrue(new RosterConfigurationValidator(content, planner).validate(config, count).valid());
            assertEquals(count == 5, validator.analyze(config, count).stream().anyMatch(issue ->
                issue.roleId().equals("scarlet_woman") && issue.mechanicId().equals("minimum_players")));
        }
        var impossible = new RosterConfiguration(new RosterCounts(2, 1, 0, 1), pool);
        assertFalse(validator.analyze(impossible, 4).stream().anyMatch(issue -> issue.roleId().equals("scarlet_woman")));
    }

    @Test void registrationPossibilitiesPreventFalsePredictability() {
        var config = configuration("clockmaker", "imp");
        assertIssue(config, "clockmaker", "no_accomplice_information_subject", SynergyCertainty.GUARANTEED,
            RoleSynergyKind.PREDICTABLE_INFORMATION);
        var pool = new HashSet<>(config.possibleRoleIds());
        pool.add("recluse");
        pool.add("poisoner");
        var withRecluse = new RosterConfiguration(new RosterCounts(2, 1, 0, 1), pool);
        assertFalse(validator.analyze(withRecluse, 4).stream().anyMatch(issue -> issue.roleId().equals("clockmaker")));
        var spyPool = new HashSet<>(configuration("professor", "general").possibleRoleIds());
        spyPool.add("spy");
        var spy = new RosterConfiguration(new RosterCounts(1, 0, 1, 1), spyPool);
        assertFalse(validator.analyze(spy, 3).stream().anyMatch(issue -> issue.roleId().equals("professor")));
    }

    @Test void unknownAndImpossibleRolesDoNotGenerateCompatibilityFindings() {
        var config = new RosterConfiguration(new RosterCounts(1, 0, 0, 1), Set.of("sage", "not_a_role"));
        assertTrue(validator.analyze(config, 2).isEmpty());
        var impossible = new RosterConfiguration(new RosterCounts(0, 0, 0, 1), configuration("sage", "general").possibleRoleIds());
        assertTrue(validator.analyze(impossible, 1).stream().noneMatch(issue -> issue.roleId().equals("sage")));
    }

    @Test void hunterSnitchWarningRequiresLegalCoexistenceAndHasConditionalCertainty() {
        var pool = new HashSet<>(Set.of("hunter", "snitch", "monk", "soldier", "chef", "washerwoman",
            "empath", "fortune_teller", "recluse"));
        var config = new RosterConfiguration(new RosterCounts(2, 1, 0, 1), pool);
        var pair = planner.findWithForcedRoles(config, 4, List.of(content.role("hunter"), content.role("snitch"))).orElseThrow();
        var before = validator.analyze(config, 4);
        var issue = before.stream().filter(value -> value.mechanicId().equals("hunter_snitch")).findFirst().orElseThrow();
        assertEquals(RoleSynergyKind.INTERACTION_RISK, issue.kind());
        assertEquals(SynergyCertainty.POSSIBLE, issue.certainty());
        assertEquals(List.of("hunter", "snitch"), issue.arguments());
        var selected = new RoleRoster(Map.of(), pair.selectedRoles(), pair.actualCounts());
        assertTrue(validator.analyzeSelected(selected, config, rules(config)).stream().anyMatch(value ->
            value.mechanicId().equals("hunter_snitch") && value.certainty() == SynergyCertainty.GUARANTEED));
        assertEquals(before, validator.analyze(config, 4));

        pool.remove("recluse");
        var forced = new RosterConfiguration(config.publicCounts(), pool);
        assertTrue(validator.analyze(forced, 4).stream().anyMatch(value -> value.mechanicId().equals("hunter_snitch")
            && value.certainty() == SynergyCertainty.GUARANTEED));
        for (String absent : List.of("hunter", "snitch")) {
            var reduced = new HashSet<>(config.possibleRoleIds());
            reduced.remove(absent);
            assertFalse(validator.analyze(new RosterConfiguration(config.publicCounts(), reduced), 4).stream()
                .anyMatch(value -> value.mechanicId().equals("hunter_snitch")));
        }
        var impossiblePair = new RosterConfiguration(new RosterCounts(3, 0, 0, 1), config.possibleRoleIds());
        assertTrue(planner.findAny(impossiblePair, 4).isPresent());
        assertFalse(validator.analyze(impossiblePair, 4).stream().anyMatch(value -> value.mechanicId().equals("hunter_snitch")));
        assertTrue(validator.analyze(config, 5).isEmpty());
    }

    private RoleRuleValues rules(RosterConfiguration config) {
        return MatchParameters.resolveRoleRules(GameConfigs.standard(), config);
    }

    private void assertIssue(RosterConfiguration config, String role, String mechanic,
            SynergyCertainty certainty, RoleSynergyKind kind) {
        var feasibility = new RosterConfigurationValidator(content, planner).validate(config, 4);
        assertTrue(feasibility.valid(), feasibility.issues().toString());
        assertTrue(validator.analyze(config, 4).stream().anyMatch(issue -> issue.roleId().equals(role)
            && issue.mechanicId().equals(mechanic) && issue.certainty() == certainty && issue.kind() == kind));
    }

    private static RosterConfiguration configuration(String affected, String... instigators) {
        var pool = new HashSet<>(Set.of("sage", "monk", "soldier", "bodyguard", "chef", "washerwoman", "empath", "fortune_teller"));
        pool.add(affected);
        pool.addAll(List.of(instigators));
        return new RosterConfiguration(new RosterCounts(3, 0, 0, 1), pool);
    }
}
