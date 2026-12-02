package net.methanium.veiled.server;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.game.content.core.CoreContent;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.network.view.reference.PublicRoleRuleView;
import net.methanium.veiled.network.view.reference.PublicRuleArgumentView;
import org.junit.jupiter.api.Test;

class PublicRosterInteractionTest {
    @Test
    void noticeUsesPublicPossibilitiesEvenWhenNeitherRoleWasSelected() {
        CoreContent.initialize();
        var content = ContentCatalog.fromRegistries();
        var planner = new RosterPlanner(content);
        var validator = new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner));
        var configuration = new RosterConfiguration(new RosterCounts(2, 1, 0, 1), Set.of(
            "hunter", "imp", "snitch", "recluse", "monk", "soldier", "chef", "washerwoman", "empath", "fortune_teller"));
        var plan = planner.findWithForcedRoles(configuration, 4,
            List.of(content.role("imp"), content.role("recluse"))).orElseThrow();
        var selected = new RoleRoster(Map.of(), plan.selectedRoles(), plan.actualCounts());
        assertFalse(selected.containsRole("hunter"));
        assertFalse(selected.containsRole("snitch"));
        var rules = MatchParameters.resolveRoleRules(GameConfigs.standard(), configuration);
        assertTrue(validator.analyzeSelected(selected, configuration, rules).stream()
            .noneMatch(issue -> issue.mechanicId().equals("hunter_snitch")));

        var base = List.of(new PublicRoleRuleView("hunter", "hunter_threshold",
            List.of(PublicRuleArgumentView.number("count", 2))));
        var publicRules = WaitingConfigurationCoordinator.addPublicInteractions(base, validator.analyze(configuration, 4));
        assertEquals(base.getFirst(), publicRules.getFirst());
        assertEquals(new PublicRoleRuleView("hunter", "hunter_snitch",
            List.of(PublicRuleArgumentView.role("snitch", "snitch"))), publicRules.getLast());
        var impossiblePair = configuration.withCounts(new RosterCounts(3, 0, 0, 1));
        assertEquals(base, WaitingConfigurationCoordinator.addPublicInteractions(base, validator.analyze(impossiblePair, 4)));
    }
}
