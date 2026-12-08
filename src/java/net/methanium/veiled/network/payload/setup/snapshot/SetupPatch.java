package net.methanium.veiled.network.payload.setup.snapshot;

import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload;

public record SetupPatch(MapSelection map, String matchPresetId, String rosterPresetId, RosterCounts counts,
        RolePoolOperation rolePool, List<RoleChange> roles, boolean resetAllOverrides,
        List<ApplyGameSettingOverridesPayload.Change> settings) {
    public record MapSelection(String id, boolean clearOverrides) {
        public MapSelection { requireId(id); }
    }
    public record RoleChange(String id, boolean enabled) {
        public RoleChange { requireId(id); }
    }
    public static final int MAX_ROSTER_COUNT = 4096;

    public SetupPatch {
        if (matchPresetId != null) requireId(matchPresetId);
        if (rosterPresetId != null) requireId(rosterPresetId);
        if (counts != null) {
            for (var archetype : net.methanium.veiled.game.content.role.definition.RoleArchetype.values()) {
                if (counts.get(archetype) < 0 || counts.get(archetype) > MAX_ROSTER_COUNT)
                    throw new IllegalArgumentException("Invalid roster count");
            }
        }
        roles = List.copyOf(roles); settings = List.copyOf(settings);
        if (roles.size() > 512 || settings.size() > GameSettingCatalog.all().size())
            throw new IllegalArgumentException("Setup patch exceeds schema limits");
        var roleIds = new HashSet<String>();
        for (var role : roles) if (!roleIds.add(role.id())) throw new IllegalArgumentException("Duplicate role change");
        var settingIds = new HashSet<String>();
        for (var setting : settings) {
            requireId(setting.setting());
            GameSettingCatalog.require(setting.setting());
            if (!settingIds.add(setting.setting()) || setting.value() == null || setting.value().length() > 256)
                throw new IllegalArgumentException("Invalid setting change");
            if (setting.clear() && !setting.value().isEmpty()) throw new IllegalArgumentException("Clear with a value");
        }
    }
    private static void requireId(String id) {
        if (id == null || id.isBlank() || id.length() > 128) throw new IllegalArgumentException("Invalid setup ID");
    }
    public boolean usesRosterContext() { return matchPresetId != null || rosterPresetId != null; }
    public static SetupPatch settings(List<ApplyGameSettingOverridesPayload.Change> changes) {
        return new SetupPatch(null, null, null, null, null, List.of(), false, changes);
    }
}
