package net.methanium.veiled.network;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.List;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.setup.room.MatchSetupIssueView;
import net.methanium.veiled.network.view.setup.room.MatchSetupMapView;
import net.methanium.veiled.network.view.setup.roster.MatchSetupRosterView;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.methanium.veiled.network.view.setup.room.SetupIssueDestination;
import net.methanium.veiled.network.view.setup.room.LobbyParticipantView;
import net.methanium.veiled.connection.JoinState;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol;

public final class MatchSetupViewCodecGameTests {
    @GameTest public void publishedCartographyPreservesReleaseAndTransferIdentity(GameTestHelper helper) {
        var epoch = java.util.UUID.randomUUID();
        var request = java.util.UUID.randomUUID();
        var key = new net.methanium.veiled.network.view.cartography.CartographyDocumentKey("catalogue", "village", "release-2", "a".repeat(64));
        var row = new net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry("release:release-2", "village", "Village", key, false, true, false, false);
        var metadata = new PublishedCartographyProtocol.Catalogue(epoch, request, 4,
            PublishedCartographyProtocol.PageStatus.AVAILABLE, null, List.of(row));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            PublishedCartographyProtocol.Catalogue.CODEC.encode(buffer, metadata);
            helper.assertTrue(metadata.equals(PublishedCartographyProtocol.Catalogue.CODEC.decode(buffer)),
                "Metadata lost browse-only release identity or permissions");
            var manifest = new PublishedCartographyProtocol.Manifest(epoch, request, key, 3, 1);
            PublishedCartographyProtocol.Manifest.CODEC.encode(buffer, manifest);
            helper.assertTrue(manifest.equals(PublishedCartographyProtocol.Manifest.CODEC.decode(buffer)), "Manifest lost epoch or request identity");
            byte[] bytes = {1, 2, 3};
            var fragment = new PublishedCartographyProtocol.Fragment(epoch, request, key, 0, bytes);
            bytes[0] = 9;
            PublishedCartographyProtocol.Fragment.CODEC.encode(buffer, fragment);
            var decoded = PublishedCartographyProtocol.Fragment.CODEC.decode(buffer);
            helper.assertTrue(decoded.epoch().equals(epoch) && decoded.requestId().equals(request) && decoded.key().equals(key)
                && java.util.Arrays.equals(decoded.bytes(), new byte[] {1, 2, 3}), "Fragment did not own its bytes and transfer identity");
            helper.assertTrue(buffer.readableBytes() == 0, "Catalogue codecs left unread data");
        } finally { buffer.release(); }
        boolean rejected = false;
        try { new PublishedCartographyProtocol.Manifest(epoch, request, key, 3, 2); }
        catch (IllegalArgumentException expected) { rejected = true; }
        helper.assertTrue(rejected, "Manifest accepted inconsistent fragment bounds");
        helper.succeed();
    }

    @GameTest public void roundTripsOnePatchContainingTheEntireSettingCatalogue(GameTestHelper helper) {
        var changes = net.methanium.veiled.config.settings.GameSettingCatalog.all().stream()
            .map(setting -> new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change(setting.id(), true, ""))
            .toList();
        var patch = new net.methanium.veiled.network.payload.setup.snapshot.SetupPatch(
            new net.methanium.veiled.network.payload.setup.snapshot.SetupPatch.MapSelection("village", true), "quick", "auto_standard",
            new net.methanium.veiled.game.content.role.roster.model.RosterCounts(5, 0, 1, 1),
            net.methanium.veiled.network.payload.setup.roster.RolePoolOperation.ENABLE_ALL,
            List.of(new net.methanium.veiled.network.payload.setup.snapshot.SetupPatch.RoleChange("chef", true)), true, changes);
        var command = new net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload(
            java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1, 2, 3, patch);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        try {
            net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload.CODEC.encode(buffer, command);
            helper.assertTrue(command.equals(net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload.CODEC.decode(buffer)),
                "Atomic patch must preserve every setting and typed operation");
            helper.assertTrue(buffer.readableBytes() == 0, "Codec did not consume the complete patch");
        } finally { buffer.release(); }
        helper.succeed();
    }

    @GameTest public void roundTripsAtomicSetupWithAndWithoutAMap(GameTestHelper helper) {
        for (String mapId : new String[] {null, "village"}) {
            var match = new MatchSetupView(4, new MatchSetupRosterView(null, 3, 2, 0, 0, 1, 0, 4, true), mapId,
                0, 0, 0, 0, 0, List.of(), List.of(), List.of(),
                net.methanium.veiled.config.model.LocatorBarMode.DOTS, net.methanium.veiled.config.model.LocatorBarMode.DOTS, false);
            var roster = new net.methanium.veiled.network.view.setup.roster.RosterSetupView(7, null, 3, List.of(), List.of(), List.of(), List.of());
            var settings = mapId == null ? null : new net.methanium.veiled.network.view.setup.settings.GameSettingsView(9, mapId, List.of(), List.of());
            var original = new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload(java.util.UUID.randomUUID(), 2, 3, 4, java.util.UUID.randomUUID(), 12,
                match, roster, settings, List.of(new net.methanium.veiled.network.view.setup.settings.MatchPresetOptionView("quick", "auto_standard", null, true)), false);
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
            try {
                net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.CODEC.encode(buffer, original);
                var decoded = net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.CODEC.decode(buffer);
                helper.assertTrue(original.equals(decoded), "Atomic snapshot must preserve all views and request identity");
                helper.assertTrue(decoded.rosterSetup().playerCount() == decoded.matchSetup().roster().playerCount(), "Roster projections disagree");
                helper.assertTrue(decoded.gameSettings() == null || decoded.gameSettings().mapId().equals(decoded.matchSetup().selectedMapId()), "Map projections disagree");
                helper.assertTrue(buffer.readableBytes() == 0, "Codec must consume the entire snapshot");
            } finally { buffer.release(); }
        }
        helper.succeed();
    }
    @GameTest public void settingsCodecPreservesEditableMapDefaults(GameTestHelper helper) {
        var original = new net.methanium.veiled.network.view.setup.settings.GameSettingsView(7, "village",
            List.of(new net.methanium.veiled.network.view.setup.settings.GameSettingEntryView("freeDayTicks", "390s (7800 ticks)",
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
                net.methanium.veiled.config.model.LocatorBarMode.HEADS, net.methanium.veiled.config.model.LocatorBarMode.DOTS, true);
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
            net.methanium.veiled.config.model.LocatorBarMode.DOTS, net.methanium.veiled.config.model.LocatorBarMode.DOTS, false);
        helper.assertTrue(ready.ready(), "Warnings alone must not block start");
        helper.succeed();
    }
}
