package net.methanium.veiled.network.view.setup.settings;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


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
