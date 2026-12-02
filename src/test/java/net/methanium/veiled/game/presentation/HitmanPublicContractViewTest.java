package net.methanium.veiled.game.presentation;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentKind;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;

class HitmanPublicContractViewTest {
    @Test
    void publicContractIsSelectedFromTheCompletedRosterWhenHitmanIsAbsent() {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        var content = net.methanium.veiled.game.content.ContentCatalog.fromRegistries();
        var counts = new net.methanium.veiled.game.content.role.roster.model.RosterCounts(2, 1, 1, 1);
        var possibleRoles = new java.util.LinkedHashSet<>(TestSessionFactory.allRoleIds());
        possibleRoles.add("hitman");
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(counts, possibleRoles);
        var builder = net.methanium.veiled.config.model.GameConfigBuilder.from(net.methanium.veiled.config.model.GameConfigs.standard());
        builder.setRoleRule("hitmanTargetListLength", "2");
        builder.setRoleRule("hitmanPublicTargetList", "true");
        var config = builder.build();
        var parameters = MatchParameters.snapshot(config, configuration);
        var rules = new net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules(roster -> !roster.containsRole("hitman")
            && net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles.hitmanEligibleRoles(roster).size() >= 2);
        var roster = new net.methanium.veiled.game.content.role.roster.search.RosterAllocator(content).allocate(
            java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> java.util.UUID.randomUUID()).toList(),
            configuration, List.of(), rules, new java.util.Random(1234L));
        var setup = net.methanium.veiled.game.content.core.roles.setup.HitmanRoleSetup.planForRoster(
            configuration, parameters, content, roster, 1234L);
        assertEquals(2, setup.publicHitmanContractRoleIds().size());
        var forced = setup.publicHitmanContractRoleIds().stream().map(content::role).toList();
        var plan = new net.methanium.veiled.game.content.role.roster.model.RosterPlan(roster.selectedRoles(), roster.actualCounts());
        assertFalse(plan.selectedRoles().stream().anyMatch(role -> role.id().equals("hitman")));
        assertTrue(setup.publicHitmanContractRoleIds().stream().allMatch(id -> plan.selectedRoles().stream()
            .anyMatch(role -> role.id().equals(id))));

        var ids = java.util.stream.IntStream.range(0, 5).mapToObj(ignored -> java.util.UUID.randomUUID()).toList();
        var assignments = new java.util.LinkedHashMap<java.util.UUID, net.methanium.veiled.game.content.role.definition.RoleDefinition>();
        for (int index = 0; index < ids.size(); index++) {
            var role = plan.selectedRoles().get(index);
            assignments.put(ids.get(index), role);
        }
        var assignedRoster = new net.methanium.veiled.game.content.role.roster.model.RoleRoster(assignments, plan.selectedRoles(), plan.actualCounts());
        var session = TestSessionFactory.create(MatchId.create(), config, configuration, ids,
            TestSessionFactory.testMap(5), assignedRoster, setup);
        new net.methanium.veiled.game.content.setup.MatchSetupService(session).initialize(assignedRoster);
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
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of()));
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
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of()));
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
        GameConfigBuilder b = TestSessionFactory.fastConfig();
        b.setRoleRule("hitmanTargetListLength", "2");
        b.setRoleRule("hitmanPublicTargetList", "true");
        b.setRoleRule("plagueInfectionInterval", "2");
        var session = TestSessionFactory.createConfiguredRoles(b.build(),
            "hitman", "monk", "soldier", "butler", "poisoner");
        session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
            new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of()));
        var rules = new PlayerViewService().build(session, session.players().get(1).id())
            .publicParameters().roleRules();

        var interval = rules.stream().filter(rule -> rule.ruleId().startsWith("plague_interval")).findFirst().orElseThrow();
        assertEquals("plague_interval_repeat", interval.ruleId());
        assertEquals("2", argument(interval, "count").value());
    }

    private static PublicRuleArgumentView argument(net.methanium.veiled.network.view.reference.PublicRoleRuleView rule,
            String name) {
        return rule.arguments().stream().filter(argument -> argument.name().equals(name)).findFirst().orElseThrow();
    }

    private static GameSession session(boolean publicContract) {
        var session = TestSessionFactory.createConfiguredRoles(config(2, publicContract),
            "hitman", "monk", "soldier", "butler", "poisoner");
        if (publicContract) {
            session.memory().set(CoreMemoryKeys.HITMAN_CONTRACT,
                new net.methanium.veiled.game.content.core.roles.state.HitmanContract(List.of("monk", "soldier"), Set.of()));
        }
        return session;
    }

    private static GameConfig config(int hitmanLength, boolean publicContract) {
        GameConfigBuilder b = TestSessionFactory.fastConfig();
        b.setRoleRule("hitmanTargetListLength", Integer.toString(hitmanLength));
        b.setRoleRule("hitmanPublicTargetList", Boolean.toString(publicContract));
        b.setRoleRule("plagueInfectionInterval", "0");
        return b.build();
    }
}
