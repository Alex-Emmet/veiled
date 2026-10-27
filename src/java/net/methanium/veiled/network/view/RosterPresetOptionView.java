package net.methanium.veiled.network.view;

import java.util.List;

public record RosterPresetOptionView(String id, boolean supportsCurrentPlayerCount, List<Integer> supportedPlayerCounts) {
    public RosterPresetOptionView {
        supportedPlayerCounts = List.copyOf(supportedPlayerCounts);
    }
}
