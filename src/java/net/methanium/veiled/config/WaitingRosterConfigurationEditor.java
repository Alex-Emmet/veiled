package net.methanium.veiled.config;

import java.util.LinkedHashSet;
import java.util.Set;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.role.RosterCounts;

public final class WaitingRosterConfigurationEditor {
    private final ContentCatalog content;

    public WaitingRosterConfigurationEditor(ContentCatalog content) {
        this.content = content;
    }

    public WaitingRosterConfig applyPreset(String presetId, int playerCount) {
        RosterPreset preset = content.preset(presetId);
        if (!preset.supports(playerCount)) throw new IllegalArgumentException("Preset '" + presetId
            + "' does not support " + playerCount + " players");
        return new WaitingRosterConfig(content.resolvePreset(preset, playerCount), preset.id());
    }

    public WaitingRosterConfig setRoleEnabled(WaitingRosterConfig current, String roleId, boolean enabled) {
        content.role(roleId);
        Set<String> roles = new LinkedHashSet<>(current.configuration().possibleRoleIds());
        if (enabled) roles.add(roleId); else roles.remove(roleId);
        return current.customized(current.configuration().withPossibleRoleIds(roles));
    }

    public WaitingRosterConfig setCounts(WaitingRosterConfig current, RosterCounts counts) {
        return current.customized(current.configuration().withCounts(counts));
    }

    public WaitingRosterConfig enableAll(WaitingRosterConfig current) {
        return current.customized(current.configuration().withPossibleRoleIds(Set.copyOf(content.roles().keySet())));
    }

    public WaitingRosterConfig disableAll(WaitingRosterConfig current) {
        return current.customized(current.configuration().withPossibleRoleIds(Set.of()));
    }
}
