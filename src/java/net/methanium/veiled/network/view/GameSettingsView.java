package net.methanium.veiled.network.view;

import java.util.List;

public record GameSettingsView(long revision, String mapId,
        List<GameSettingEntryView> settings, List<GameConfigIssueView> issues) {
    public GameSettingsView { settings = List.copyOf(settings); issues = List.copyOf(issues); }
    public boolean valid() { return issues.isEmpty(); }
}
