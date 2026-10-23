package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.client.ClientText;
import net.methanium.veiled.client.RoleSetupIssueText;
import net.methanium.veiled.game.role.synergy.*;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.*;
import net.minecraft.locale.Language;
import org.junit.jupiter.api.Test;

class SynergyIssueTextTest {
    @Test void everyEmittedRuleHasAnEnglishAndGermanMessageAndTitle() throws Exception {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        net.methanium.veiled.game.core.CoreAbilities.initialize();
        net.methanium.veiled.game.role.RoleRegistry.initialize();
        net.methanium.veiled.game.core.CoreRoles.initialize();
        var content = net.methanium.veiled.game.ContentCatalog.fromRegistries();
        var configuration = new net.methanium.veiled.game.role.RosterConfiguration(
            new net.methanium.veiled.game.role.RosterCounts(3, 0, 0, 1), content.roles().keySet());
        var values = net.methanium.veiled.game.MatchParameters.resolveRoleRules(
            net.methanium.veiled.config.GameConfigs.standard(), configuration);
        var rules = RoleSynergyRules.forContext(new RoleSynergyContext(content, configuration, values));
        var codes = new java.util.HashSet<String>();
        for (var rule : rules) {
            for (var certainty : SynergyCertainty.values()) {
                if (certainty == SynergyCertainty.POSSIBLE
                        && (rule.kind() == RoleSynergyKind.PREDICTABLE_INFORMATION
                            || rule.mechanicId().equals("no_other_good"))) continue;
                codes.add(new RoleSynergyIssue(
                    rule.affectedRoleId(), rule.mechanicId(), rule.kind(), certainty).code());
            }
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
                String text = net.methanium.veiled.client.SynergyIssueText.message(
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
                var arguments = List.of("scarlet_woman", "5");
                String roster = RoleSetupIssueText.message(new RoleSetupIssueView(RoleSetupIssueSeverity.WARNING, code, arguments)).getString();
                String match = MatchSetupIssueText.message(new MatchSetupIssueView(IssueSeverity.WARNING, code,
                    "roster", SetupIssueDestination.ROLES, arguments)).getString();
                assertEquals(roster, match);
                assertTrue(roster.contains(ClientText.role("scarlet_woman").getString()));
                assertTrue(roster.contains("5"));
                assertFalse(roster.contains("scarlet_woman"));
                assertTrue(Language.getInstance().has("validation.veiled." + code + ".title"));
            }
        }
    }
}
