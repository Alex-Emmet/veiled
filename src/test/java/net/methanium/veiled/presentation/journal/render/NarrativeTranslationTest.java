package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.game.mechanics.win.rules.*;

import static org.junit.jupiter.api.Assertions.*;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.presentation.text.GameTerm;
import net.methanium.veiled.presentation.text.VeiledMarkup;
import org.junit.jupiter.api.Test;

class NarrativeTranslationTest {
    @Test
    void sharedParserPreservesVisibleTextAndTerms() {
        var parsed = VeiledMarkup.parse("choose a [[term:living|Living]] player who [[chance:mayor_redirect|may]] survive");
        assertEquals("choose a Living player who may survive", parsed.plainText());
        assertEquals(java.util.Set.of(GameTerm.LIVING), parsed.terms());
        assertThrows(IllegalArgumentException.class, () -> VeiledMarkup.parse("[[term:unknown|Unknown]]"));
    }

    @Test
    void everyRoleDescriptionUsesKnownMarkupAndTranslations() {
        RoleRegistry.initialize();
        for (var role : RoleRegistry.all()) {
            // Other tests register synthetic development content in the shared registry.
            if (role.id().startsWith("test_")) continue;
            assertTrue(EnglishCatalog.hasText(role.nameTranslationKey()), role.id());
            assertTrue(EnglishCatalog.hasText(role.abilityTranslationKey()), role.id());
            verifyDescription(role.abilityTranslationKey());
            if (role.afterDeathTranslationKey() != null && !role.afterDeathTranslationKey().isBlank())
                verifyDescription(role.afterDeathTranslationKey());
            for (var rule : role.winRules()) assertTrue(EnglishCatalog.hasText(rule.descriptionTranslationKey()), rule.id());
        }
        for (var rule : StandardWinRules.globalRules())
            assertTrue(EnglishCatalog.hasText(rule.descriptionTranslationKey()), rule.id());
    }

    @Test
    void allSharedTermDefinitionsExist() {
        for (var term : GameTerm.values()) {
            verifyDescription(term.nameTranslationKey());
            verifyDescription(term.descriptionTranslationKey());
        }
    }

    @Test
    void strictTranslationAccessRejectsMissingKeys() {
        assertThrows(IllegalArgumentException.class, () -> EnglishCatalog.requireText("missing.narrative.translation"));
        assertThrows(IllegalArgumentException.class, () -> EnglishCatalog.plainText("missing.narrative.translation"));
        assertEquals("missing.audit.translation", EnglishCatalog.text("missing.audit.translation"));
    }

    private void verifyDescription(String key) {
        var parsed = VeiledMarkup.parse(EnglishCatalog.requireText(key));
        assertFalse(parsed.plainText().contains("[["), key);
        for (var term : parsed.terms()) {
            assertTrue(EnglishCatalog.hasText(term.nameTranslationKey()), term.id());
            assertTrue(EnglishCatalog.hasText(term.descriptionTranslationKey()), term.id());
        }
    }
}
