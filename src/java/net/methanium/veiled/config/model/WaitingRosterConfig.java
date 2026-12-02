package net.methanium.veiled.config.model;

import java.util.Objects;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public record WaitingRosterConfig(RosterConfiguration configuration, String sourcePresetId, boolean automaticallyAdapt) {
    public WaitingRosterConfig(RosterConfiguration configuration, String sourcePresetId) {
        this(configuration, sourcePresetId, sourcePresetId != null);
    }
    public WaitingRosterConfig {
        Objects.requireNonNull(configuration, "configuration");
        if (sourcePresetId != null && sourcePresetId.isBlank()) sourcePresetId = null;
    }

    public static WaitingRosterConfig empty() {
        return new WaitingRosterConfig(RosterConfiguration.empty(), null);
    }

    public WaitingRosterConfig customized(RosterConfiguration next) {
        return new WaitingRosterConfig(next, null);
    }
}
