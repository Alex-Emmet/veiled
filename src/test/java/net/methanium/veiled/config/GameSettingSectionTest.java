package net.methanium.veiled.config;

import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.config.settings.GameSettingSection;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class GameSettingSectionTest {
    @Test void settingsHaveSemanticSectionsAndRoleOwnership() {
        for (var key : GameSettingKey.values()) {
            assertNotNull(key.section(), key.id());
            assertEquals(key.section() != GameSettingSection.ROLE, key.globalSetting(), key.id());
            if (!key.globalSetting()) {
                assertNotEquals(GameSettingSection.TIMING, key.section());
                assertNotEquals(GameSettingSection.MATCH_RULES, key.section());
            }
        }
        assertEquals("general", GameSettingCatalog.require("generalDayNumber").ownerRoleId().orElseThrow());
        assertEquals(15, java.util.Arrays.stream(GameSettingKey.values()).filter(key -> key.section() == GameSettingSection.TIMING).count());
        assertEquals(5, java.util.Arrays.stream(GameSettingKey.values()).filter(key -> key.section() == GameSettingSection.MATCH_RULES).count());
    }
}
