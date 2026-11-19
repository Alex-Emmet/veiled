package net.methanium.veiled.config;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.config.settings.GameSettingDefinition;
import net.methanium.veiled.config.settings.GameSettingSection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GameSettingCatalogTest {
    @Test
    void settingIdsAreUniqueAndRoleRulesHaveOwners() {
        var definitions = GameSettingCatalog.all();
        assertEquals(definitions.size(), definitions.stream().map(GameSettingDefinition::id).distinct().count());
        assertTrue(definitions.stream().filter(setting -> setting.section() == GameSettingSection.ROLE)
            .allMatch(setting -> setting.ownerRoleId().isPresent()));
        assertFalse(definitions.isEmpty());
        var config = GameConfigs.standard();
        for (var definition : definitions.stream().filter(setting -> setting.section() == GameSettingSection.ROLE).toList()) {
            Object value = definition.configuredValue(config);
            assertEquals(value, definition.parse(definition.format(value)), definition.id());
        }
    }

    @Test
    void roleValuesSetAndClearThroughTheCatalog() {
        var setting = GameSettingCatalog.require("devourerWinThreshold");
        var defaults = GameConfigs.standard();
        var changed = setting.set(defaults, "3");
        assertEquals(3, changed.devourerWinThreshold());
        assertEquals(3, setting.parse(setting.format(setting.configuredValue(changed))));

        var overrides = setting.setOverride(GameConfigOverrides.none(), "4");
        assertEquals(4, setting.overrideValue(overrides));
        assertEquals(GameConfigOverrides.none(), setting.clearOverride(overrides));
    }

    @Test
    void roleRulesPersistAsFlatIdKeyedObjects() {
        var gson = net.methanium.veiled.map.persistence.MapJson.create();
        var config = GameConfigs.standard();
        String json = gson.toJson(config);
        var roleRules = com.google.gson.JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("roleRules");
        assertTrue(roleRules.has("generalDayNumber"));
        assertEquals("0", roleRules.get("generalDayNumber").getAsString());
        assertEquals(config, gson.fromJson(json, GameConfig.class));
        var overrides = GameSettingCatalog.require("devourerWinThreshold")
            .setOverride(GameConfigOverrides.none(), "3");
        String overrideJson = gson.toJson(overrides);
        var overrideRules = com.google.gson.JsonParser.parseString(overrideJson).getAsJsonObject().getAsJsonObject("roleRules");
        assertEquals("3", overrideRules.get("devourerWinThreshold").getAsString());
        assertEquals(overrides, gson.fromJson(overrideJson, GameConfigOverrides.class));
    }
}
