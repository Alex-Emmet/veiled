package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.role.RoleRuleConfig;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.network.view.PublicRuleArgumentKind;
import net.methanium.veiled.network.view.PublicRuleArgumentView;

class HitmanPublicContractViewTest {
    @Test
    void productionSetupForcesPublicContractRolesWhenHitmanIsAbsent() {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        var content = net.methanium.veiled.game.ContentCatalog.fromRegistries();
        var counts = new net.methanium.veiled.game.role.RosterCounts(2, 1, 1, 1);
        var possibleRoles = new java.util.LinkedHashSet<>(TestSessionFactory.allRoleIds());
        possibleRoles.add("hitman");
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(counts, possibleRoles);
        var builder = net.methanium.veiled.config.GameConfigBuilder.from(net.methanium.veiled.config.GameConfigs.standard());
        builder.setRoleRule("hitmanTargetListLength", "2");
        builder.setRoleRule("hitmanPublicTargetList", "true");
        var config = builder.build();
        var parameters = MatchParameters.snapshot(config, configuration);
        var setup = net.methanium.veiled.game.core.CoreNextRoleSetup.planBeforeRoster(
            configuration, parameters, content, 5, 1234L);
        assertEquals(2, setup.publicHitmanContractRoleIds().size());
        var forced = setup.publicHitmanContractRoleIds().stream().map(content::role).toList();
        var plan = new net.methanium.veiled.game.role.RosterPlanner(content)
            .findWithForcedRolesExcluding(configuration, 5, forced, "hitman").orElseThrow();
        assertFalse(plan.selectedRoles().stream().anyMatch(role -> role.id().equals("hitman")));
        assertTrue(setup.publicHitmanContractRoleIds().stream().allMatch(id -> plan.selectedRoles().stream()
            .anyMatch(role -> role.id().equals(id))));

        var ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> java.util.UUID.randomUUID()).toList();
        var assignments = new java.util.LinkedHashMap<java.util.UUID, net.methanium.veiled.game.role.RoleDefinition>();
        for (int index = 0; index < ids.size(); index++) {
            var role = plan.selectedRoles().get(index);
            assignments.put(ids.get(index), role);
        }
        var roster = new net.methanium.veiled.game.role.RoleRoster(assignments, plan.selectedRoles(), plan.actualCounts());
        var session = TestSessionFactory.create(MatchId.create(), config, configuration, ids,
            TestSessionFactory.testMap(5), roster, setup);
        new net.methanium.veiled.game.setup.MatchSetupService(session).initialize(roster);
        assertTrue(session.playersBySeat().stream().noneMatch(player ->
            player.role().definition().id().equals("hitman")));
        assertTrue(setup.publicHitmanContractRoleIds().stream().allMatch(roleId -> session.playersBySeat().stream()
            .anyMatch(player -> player.role().definition().id().equals(roleId))));

        var contract = session.memory().get(CoreMemoryKeys.HITMAN_CONTRACT).orElseThrow();
        assertEquals(setup.publicHitmanContractRoleIds(), contract.targetRoleIds());
        var view = new PlayerViewService().build(session, ids.getFirst());
        assertEquals(setup.publicHitmanContractRoleIds(), view.publicParameters().publicHitmanTargetRoleIds());
    }

    @Test
    void possibleAbsentHitmanStillExposesGeneratedPublicContract() {
        var session = TestSessionFactory.createConfiguredRoles(config(2, true), Set.of("hitman"),
            "monk", "soldier", "butler", "poisoner", "spy");
        // The roster contains no actual Hitman player; the contract is still generated and published.
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));
        var viewer = session.players().get(1);

        var view = new PlayerViewService().build(session, viewer.id());

        var publicTargets = view.publicParameters().publicHitmanTargetRoleIds();
        assertEquals(List.of("monk", "soldier"), publicTargets);
        var actualRoleIds = session.playersBySeat().stream()
            .map(player -> player.role().definition().id()).collect(java.util.stream.Collectors.toSet());
        assertTrue(publicTargets.stream().allMatch(actualRoleIds::contains),
            "public contract roles must come from the actual roster");
    }

    @Test
    void privateContractIsNotProjectedPublicly() {
        var session = session(false);
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));
        var viewer = session.players().get(1);

        var view = new PlayerViewService().build(session, viewer.id());

        assertTrue(view.publicParameters().publicHitmanTargetRoleIds().isEmpty());
    }

    @Test
    void publicRulesCarryProgressSettingAndSplitPlagueInterval() {
        var session = session(true);
        var rules = new PlayerViewService().build(session, session.players().get(1).id())
            .publicParameters().roleRules();

        var progress = rules.stream().filter(rule -> rule.ruleId().equals("hitman_progress")).findFirst().orElseThrow();
        assertEquals("hitman", progress.ownerRoleId());
        assertEquals(PublicRuleArgumentKind.TRANSLATION, argument(progress, "mode").kind());
        assertEquals("letter.veiled.roster.setting.enabled", argument(progress, "mode").value());

        var interval = rules.stream().filter(rule -> rule.ruleId().startsWith("plague_interval")).toList();
        assertEquals(1, interval.size());
        assertEquals("plague_interval_once", interval.getFirst().ruleId());

        assertTrue(rules.stream().noneMatch(rule -> rule.ruleId().equals("plague_interval")));
    }

    @Test
    void positivePlagueIntervalUsesRepeatRuleWithCount() {
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 5, 1, 5, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            3, 3, 1, 5, 1.0, new RoleRuleConfig(Map.of(
                "hitmanTargetListLength", "2",
                "hitmanPublicTargetList", "true",
                "plagueInfectionInterval", "2")));
        var session = TestSessionFactory.createConfiguredRoles(config,
            "hitman", "monk", "soldier", "butler", "poisoner");
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));
        var rules = new PlayerViewService().build(session, session.players().get(1).id())
            .publicParameters().roleRules();

        var interval = rules.stream().filter(rule -> rule.ruleId().startsWith("plague_interval")).findFirst().orElseThrow();
        assertEquals("plague_interval_repeat", interval.ruleId());
        assertEquals("2", argument(interval, "count").value());
    }

    private static PublicRuleArgumentView argument(net.methanium.veiled.network.view.PublicRoleRuleView rule,
            String name) {
        return rule.arguments().stream().filter(argument -> argument.name().equals(name)).findFirst().orElseThrow();
    }

    private static GameSession session(boolean publicContract) {
        var session = TestSessionFactory.createConfiguredRoles(config(2, publicContract),
            "hitman", "monk", "soldier", "butler", "poisoner");
        if (publicContract) {
            session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
                new net.methanium.veiled.game.core.HitmanContract(List.of("monk", "soldier"), Set.of()));
        }
        return session;
    }

    private static GameConfig config(int hitmanLength, boolean publicContract) {
        return new GameConfig(1, 1, 1, 1, 1, 1, 1, 5, 1, 5, 1, 1, 1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            3, 3, 1, 5, 1.0, new RoleRuleConfig(Map.of(
                "hitmanTargetListLength", Integer.toString(hitmanLength),
                "hitmanPublicTargetList", Boolean.toString(publicContract),
                "plagueInfectionInterval", "0")));
    }
}
