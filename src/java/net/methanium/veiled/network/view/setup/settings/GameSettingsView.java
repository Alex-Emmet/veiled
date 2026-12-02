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

public record GameSettingsView(long revision, String mapId,
        List<GameSettingEntryView> settings, List<GameConfigIssueView> issues) {
    public GameSettingsView { settings = List.copyOf(settings); issues = List.copyOf(issues); }
    public boolean valid() { return issues.isEmpty(); }
}
