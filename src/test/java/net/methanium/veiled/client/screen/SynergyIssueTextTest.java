package net.methanium.veiled.client.screen;
import net.methanium.veiled.client.screen.setup.dashboard.MatchSetupIssueText;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.client.setup.RoleSetupIssueText;
import net.methanium.veiled.game.content.role.synergy.*;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.locale.Language;
import org.junit.jupiter.api.Test;

class SynergyIssueTextTest {
    @Test void everyEmittedRuleHasAnEnglishAndGermanMessageAndTitle() throws Exception {
        var content = net.methanium.veiled.game.fixtures.TestSessionFactory.initializeCoreContent();
        var configuration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new net.methanium.veiled.game.content.role.roster.model.RosterCounts(3, 0, 0, 1), content.roles().keySet());
        var values = net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(
            net.methanium.veiled.config.model.GameConfigs.standard(), configuration);
        var rules = RoleSynergyRules.forContext(new RoleSynergyContext(content, configuration, values));
        var codes = new java.util.HashSet<String>();
        for (var rule : rules) {
            if (rule.producerRoleIds().isEmpty()) continue;
            codes.add(new RoleSynergyIssue(rule.affectedRoleId(), rule.mechanicId(), rule.kind(),
                SynergyCertainty.GUARANTEED).code());
        }
        codes.add("roster.synergy.minimum_players.unusable.guaranteed");
        for (var certainty : SynergyCertainty.values())
            codes.add(new RoleSynergyIssue("hunter", "hunter_snitch", RoleSynergyKind.INTERACTION_RISK,
                certainty, List.of("hunter", "snitch")).code());
        for (String locale : List.of("en_us", "de_de")) {
            try (var translations = new LetterTranslations(locale)) {
                for (String code : codes) {
                    assertTrue(Language.getInstance().has("validation.veiled." + code), locale + ": " + code);
                    assertTrue(Language.getInstance().has("validation.veiled." + code + ".title"), locale + ": " + code);
                }
            }
        }
    }

    @Test void hunterSnitchLocalizesBothRoleArguments() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var translations = new LetterTranslations(locale)) {
                String text = net.methanium.veiled.client.setup.SynergyIssueText.message(
                    "roster.synergy.hunter_snitch.interaction_risk.possible", List.of("hunter", "snitch")).getString();
                assertTrue(text.startsWith(ClientText.role("hunter").getString()
                    + (locale.equals("en_us") ? " and " : " und ") + ClientText.role("snitch").getString()));
                assertFalse(text.contains("snitch"));
            }
        }
    }

    @Test void bothSetupScreensLocalizeRoleNamesAndThresholdsInBothLanguages() throws Exception {
        String code = "roster.synergy.minimum_players.unusable.guaranteed";
        for (String locale : List.of("en_us", "de_de")) {
            try (var translations = new LetterTranslations(locale)) {
                var arguments = List.of("scarlet_woman", "6");
                String roster = RoleSetupIssueText.message(new RoleSetupIssueView(RoleSetupIssueSeverity.WARNING, code, arguments)).getString();
                String match = MatchSetupIssueText.message(new MatchSetupIssueView(IssueSeverity.WARNING, code,
                    "roster", SetupIssueDestination.ROLES, arguments)).getString();
                assertEquals(roster, match);
                assertTrue(roster.contains(ClientText.role("scarlet_woman").getString()));
                assertTrue(roster.contains("6"));
                assertFalse(roster.contains("scarlet_woman"));
                assertTrue(Language.getInstance().has("validation.veiled." + code + ".title"));
            }
        }
    }
}
