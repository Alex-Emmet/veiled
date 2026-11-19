package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfigBuilder;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigOverridesBuilder;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingSection;
import net.methanium.veiled.config.settings.GameSettingType;
import net.methanium.veiled.config.validation.ConfigValidationException;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LocatorBarModeTest {
    @Test void defaultsAndOverridesRemainIndependent() {
        var defaults = GameConfigs.standard();
        assertEquals(LocatorBarMode.DOTS, defaults.locatorBarMode());
        var setting = GameSettingCatalog.require("locatorBarMode");
        assertEquals(GameSettingType.CHOICE, setting.type());
        assertEquals(GameSettingSection.PRESENTATION, setting.section());
        assertEquals(java.util.List.of("OFF", "DOTS", "HEADS"), setting.allowedValues());
        var overrides = setting.setOverride(GameConfigOverrides.none(), "heads");
        assertEquals(LocatorBarMode.HEADS, GameConfigResolver.resolve(defaults, overrides).locatorBarMode());
        assertEquals(LocatorBarMode.DOTS, defaults.locatorBarMode());
        assertEquals(overrides, GameConfigOverridesBuilder.from(overrides).build());
        assertEquals(LocatorBarMode.DOTS, GameConfigResolver.resolve(defaults,
            setting.clearOverride(overrides)).locatorBarMode());
        assertEquals(defaults, GameConfigBuilder.from(defaults).build());
        assertEquals(LocatorBarMode.DOTS, GameConfigOverrides.all(defaults).locatorBarMode());
        assertThrows(ConfigValidationException.class, () -> setting.parse("unknown"));
        assertFalse(LocatorBarMode.OFF.enabled());
    }
}
