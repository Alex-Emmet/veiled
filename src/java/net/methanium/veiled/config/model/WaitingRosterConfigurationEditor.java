package net.methanium.veiled.config.model;

import net.methanium.veiled.game.content.*;

import net.methanium.veiled.config.presets.RosterPreset;

import java.util.LinkedHashSet;
import java.util.Set;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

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
        var family = net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON.contains(roleId)
            ? net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON
            : net.methanium.veiled.game.content.role.definition.RoleFamilies.POTENTIAL_MAN.contains(roleId)
                ? net.methanium.veiled.game.content.role.definition.RoleFamilies.POTENTIAL_MAN : Set.of(roleId);
        if (enabled) roles.addAll(family); else roles.removeAll(family);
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
