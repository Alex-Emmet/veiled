package net.methanium.veiled.config;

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
        var gson = new com.google.gson.Gson();
        var config = GameConfigs.standard();
        String json = gson.toJson(config);
        assertTrue(json.contains("\"roleRules\":{"));
        assertTrue(json.contains("\"generalDayNumber\":\"0\""));
        assertEquals(config, gson.fromJson(json, GameConfig.class));
        var overrides = GameSettingCatalog.require("devourerWinThreshold")
            .setOverride(GameConfigOverrides.none(), "3");
        String overrideJson = gson.toJson(overrides);
        assertTrue(overrideJson.contains("\"roleRules\":{\"devourerWinThreshold\":\"3\"}"));
        assertEquals(overrides, gson.fromJson(overrideJson, GameConfigOverrides.class));
    }
}
