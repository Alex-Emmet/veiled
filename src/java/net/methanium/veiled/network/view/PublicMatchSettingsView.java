package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

public record PublicMatchSettingsView(UUID matchId, List<Entry> entries) {
    public PublicMatchSettingsView { entries = List.copyOf(entries); }
    public record Entry(String settingId, String effectiveValue) {}
}
