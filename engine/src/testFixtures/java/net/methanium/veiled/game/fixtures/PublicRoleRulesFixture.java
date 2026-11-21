package net.methanium.veiled.game.fixtures;

import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;
import net.methanium.veiled.game.session.state.RoleRuleValues;

public final class PublicRoleRulesFixture {
    private PublicRoleRulesFixture() {}
    public static RoleRuleValues values(Map<String, Object> additionalOverrides) {
        var values = new LinkedHashMap<String, Object>();
        for (var setting : CoreRoleRuleSettings.all()) values.put(setting.id(), setting.standardValue());
        values.put("generalDayNumber", 3);
        values.put("hitmanTargetListLength", 2);
        values.put("martyrStartDay", 3);
        values.put("demagogueExecutionThreshold", 2);
        values.putAll(additionalOverrides);
        return new RoleRuleValues(values);
    }
}
