package net.methanium.veiled.network.view;

import java.util.List;

public record MatchPresetOptionView(String id, String rosterPresetId, String mapId,
        boolean supportsCurrentPlayerCount, boolean applicable, String errorKey,
        List<MatchPresetSettingDifferenceView> changes) {
    public MatchPresetOptionView {
        changes = List.copyOf(changes);
    }

    public MatchPresetOptionView(String id, String rosterPresetId, String mapId,
            boolean supportsCurrentPlayerCount) {
        this(id, rosterPresetId, mapId, supportsCurrentPlayerCount,
            supportsCurrentPlayerCount, "", List.of());
    }
}
