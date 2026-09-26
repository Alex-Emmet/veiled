package net.methanium.veiled.network.view;

import java.util.List;

public record GameSettingsView(long revision, String mapId,
        List<GameSettingEntryView> settings, List<String> errors) {
    public GameSettingsView { settings = List.copyOf(settings); errors = List.copyOf(errors); }
    public boolean valid() { return errors.isEmpty(); }
}
