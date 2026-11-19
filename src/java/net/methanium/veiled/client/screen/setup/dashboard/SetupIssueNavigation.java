package net.methanium.veiled.client.screen.setup.dashboard;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;

import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.setup.settings.GameSettingListScreen;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;

import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;

import net.methanium.veiled.client.setup.ClientRosterSetupState;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SetupIssueNavigation {
    private SetupIssueNavigation() {}
    static boolean canOpen(MatchSetupIssueView issue) {
        return switch (issue.destination()) {
            case PARTICIPANTS, MAP_SELECTION, PRESET_SELECTION, ROLES, GAME_SETTING -> true;
            case MAP_MAINTENANCE, RUNTIME, NONE -> false;
        };
    }
    static void open(Screen back, MatchSetupIssueView issue) {
        var client = Minecraft.getInstance();
        if (RoomNavigation.required() && issue.destination() != net.methanium.veiled.network.view.setup.room.SetupIssueDestination.PRESET_SELECTION
                && issue.destination() != net.methanium.veiled.network.view.setup.room.SetupIssueDestination.NONE
                && issue.destination() != net.methanium.veiled.network.view.setup.room.SetupIssueDestination.RUNTIME
                && issue.destination() != net.methanium.veiled.network.view.setup.room.SetupIssueDestination.MAP_MAINTENANCE) {
            var root = RoomNavigation.root();
            client.gui.setScreen(root);
            root.showIssue(issue);
            return;
        }
        switch (issue.destination()) {
            case ROLES -> client.gui.setScreen(new RosterSetupScreen(back));
            case PARTICIPANTS, MAP_SELECTION, PRESET_SELECTION -> {
                var root = back instanceof SetupDashboardScreen setup ? setup : new SetupDashboardScreen();
                client.gui.setScreen(root);
                if (issue.destination() == net.methanium.veiled.network.view.setup.room.SetupIssueDestination.PARTICIPANTS) root.showParticipants();
                else if (issue.destination() == net.methanium.veiled.network.view.setup.room.SetupIssueDestination.PRESET_SELECTION) root.showPresets();
                else root.showMaps();
            }
            case GAME_SETTING -> {
                var definition = GameSettingCatalog.require(issue.path());
                if (definition.ownerRoleId().isPresent()) {
                    String roleId = definition.ownerRoleId().orElseThrow();
                    var role = ClientRosterSetupState.entry(roleId).orElse(null);
                    Screen parent = role == null ? back : new RoleInfoScreen(back, role.role());
                    client.gui.setScreen(new GameSettingListScreen(parent, Component.translatable("screen.veiled.setup.game_settings"),
                        key -> key.ownerRoleId().filter(roleId::equals).isPresent()).highlight(issue.path()));
                } else client.gui.setScreen(new SetupGameSettingsScreen(back, definition.section(), issue.path()));
            }
            case MAP_MAINTENANCE, RUNTIME, NONE -> {}
        }
    }
}
