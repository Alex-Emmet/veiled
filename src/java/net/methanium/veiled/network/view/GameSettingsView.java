package net.methanium.veiled.network.view;

import java.util.List;

public record GameSettingsView(long revision, String mapId,
        List<GameSettingEntryView> settings, List<String> issueCodes) {
    public GameSettingsView { settings = List.copyOf(settings); issueCodes = List.copyOf(issueCodes); }
    public boolean valid() { return issueCodes.isEmpty(); }
}
