package net.methanium.veiled.network;

import java.util.List;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.methanium.veiled.network.view.MatchSetupRosterView;
import net.methanium.veiled.network.view.MatchSetupView;
import net.methanium.veiled.network.view.SetupIssueDestination;
import net.methanium.veiled.network.view.LobbyParticipantView;
import net.methanium.veiled.server.JoinState;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class MatchSetupViewCodecGameTests {
    @GameTest public void roundTripsAtomicSetupWithAndWithoutAMap(GameTestHelper helper) {
        for (String mapId : new String[] {null, "village"}) {
            var match = new MatchSetupView(4, new MatchSetupRosterView(null, 3, 2, 0, 0, 1, 0, 4, true), mapId,
                0, 0, 0, 0, 0, List.of(), List.of(), List.of(),
                net.methanium.veiled.config.LocatorBarMode.DOTS, net.methanium.veiled.config.LocatorBarMode.DOTS, false);
            var roster = new net.methanium.veiled.network.view.RosterSetupView(7, null, 3, List.of(), List.of(), List.of(), List.of());
            var settings = mapId == null ? null : new net.methanium.veiled.network.view.GameSettingsView(9, mapId, List.of(), List.of());
            var original = new net.methanium.veiled.network.payload.setup.SetupSnapshotPayload(java.util.UUID.randomUUID(), 12,
                match, roster, settings, List.of(new net.methanium.veiled.network.view.MatchPresetOptionView("quick", "auto_standard", null, true)));
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
            try {
                net.methanium.veiled.network.payload.setup.SetupSnapshotPayload.CODEC.encode(buffer, original);
                var decoded = net.methanium.veiled.network.payload.setup.SetupSnapshotPayload.CODEC.decode(buffer);
                helper.assertTrue(original.equals(decoded), "Atomic snapshot must preserve all views and request identity");
                helper.assertTrue(decoded.rosterSetup().playerCount() == decoded.matchSetup().roster().playerCount(), "Roster projections disagree");
                helper.assertTrue(decoded.gameSettings() == null || decoded.gameSettings().mapId().equals(decoded.matchSetup().selectedMapId()), "Map projections disagree");
                helper.assertTrue(buffer.readableBytes() == 0, "Codec must consume the entire snapshot");
            } finally { buffer.release(); }
        }
        helper.succeed();
    }
    @GameTest public void settingsCodecPreservesEditableMapDefaults(GameTestHelper helper) {
        var original = new net.methanium.veiled.network.view.GameSettingsView(7, "village",
            List.of(new net.methanium.veiled.network.view.GameSettingEntryView("freeDayTicks", "390s (7800 ticks)",
                "420s (8400 ticks)", "420s (8400 ticks)", "TICKS", "7m", "390s")), List.of());
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            GameSettingsViewCodec.CODEC.encode(buffer, original);
            helper.assertTrue(original.equals(GameSettingsViewCodec.CODEC.decode(buffer)), "Settings codec must preserve editable defaults");
        } finally { buffer.release(); }
        helper.succeed();
    }
    @GameTest public void roundTripsNullableSelectionsAndEveryIssueField(GameTestHelper helper) {
        var warning = new MatchSetupIssueView(IssueSeverity.WARNING, "player.roster.offline_explicit", "players", SetupIssueDestination.PARTICIPANTS, List.of("Alice"));
        var synergy = new MatchSetupIssueView(IssueSeverity.WARNING,
            "roster.synergy.minimum_players.unusable.guaranteed", "roster", SetupIssueDestination.ROLES,
            List.of("scarlet_woman", "5"));
        var error = new MatchSetupIssueView(IssueSeverity.ERROR, "map.acoustic.missing", "map", SetupIssueDestination.MAP_MAINTENANCE, List.of("village", "7"));
        var participants = java.util.Arrays.stream(JoinState.values()).map(state -> new LobbyParticipantView(
            java.util.UUID.randomUUID(), state.name(), state, state != JoinState.EXPLICIT_YES, state.participates(state != JoinState.EXPLICIT_YES))).toList();
        var maps = List.of(new MatchSetupMapView("village", "Village", 14, 2, false, List.of(error)),
            new MatchSetupMapView("monastery", "Monastery", 12, 3, true, List.of()));
        for (String selection : new String[] { null, "village" }) {
            var original = new MatchSetupView(42, new MatchSetupRosterView(selection == null ? null : "standard",
                10, 6, 2, 1, 1, 0, 18, true), selection, 5, 1, 2, 1, 1, participants, maps, List.of(warning, synergy, error),
                net.methanium.veiled.config.LocatorBarMode.HEADS, net.methanium.veiled.config.LocatorBarMode.DOTS, true);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
            try {
                MatchSetupViewCodec.CODEC.encode(buffer, original);
                helper.assertTrue(original.equals(MatchSetupViewCodec.CODEC.decode(buffer)), "Setup codec must preserve every field");
                helper.assertTrue(buffer.readableBytes() == 0, "Setup codec must consume the entire view");
                helper.assertTrue(!original.ready(), "Errors must block start");
                helper.assertTrue(selection == null ? original.selectedMap() == null : original.selectedMap().id().equals(selection),
                    "Selected map lookup must handle null selections");
            } finally { buffer.release(); }
        }
        var ready = new MatchSetupView(43, new MatchSetupRosterView(null, 10, 6, 2, 1, 1, 0, 18, true),
            null, 0, 0, 0, 0, 0, participants, List.of(), List.of(warning, synergy),
            net.methanium.veiled.config.LocatorBarMode.DOTS, net.methanium.veiled.config.LocatorBarMode.DOTS, false);
        helper.assertTrue(ready.ready(), "Warnings alone must not block start");
        helper.succeed();
    }
}
