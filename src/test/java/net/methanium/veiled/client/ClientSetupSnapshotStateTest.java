package net.methanium.veiled.client;

import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.*;
import static net.methanium.veiled.client.setup.ClientSetupSnapshotState.Acceptance.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

class ClientSetupSnapshotStateTest {
    private static final UUID EPOCH = UUID.randomUUID();
    @AfterEach void clear() { ClientSetupSnapshotState.clear(); ClientRoomState.clear(); ClientBookReferenceState.clear(); }

    @Test void rejectsReorderedResponsesAndKeepsEqualRevisionData() {
        ClientRoomState.update(ClientBookReferenceStateTest.room(EPOCH, null, null));
        var newer = snapshot(2);
        assertEquals(INSTALLED, ClientSetupSnapshotState.accept(newer));
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(snapshot(1)));
        var repeated = snapshot(2);
        assertNotEquals(newer.requestId(), repeated.requestId());
        assertEquals(UNCHANGED, ClientSetupSnapshotState.accept(repeated));
        assertSame(newer, ClientSetupSnapshotState.current());
        assertEquals(INSTALLED, ClientSetupSnapshotState.accept(snapshot(3)));
        ClientSetupSnapshotState.clear();
        assertNull(ClientSetupSnapshotState.current());
    }

    @Test void rejectsWrongRoomInconsistentSlicesAndRevokedPermission() {
        var room = ClientBookReferenceStateTest.room(EPOCH, null, null);
        ClientRoomState.update(room);
        var snapshot = snapshot(1);
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(new SetupSnapshotPayload(UUID.randomUUID(), 0, 0, 0,
            snapshot.requestId(), 1, snapshot.matchSetup(), snapshot.rosterSetup(), null, List.of(), false)));
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(new SetupSnapshotPayload(EPOCH, 0, 0, 0,
            snapshot.requestId(), 1, snapshot.matchSetup(), snapshot.rosterSetup(),
            new GameSettingsView(1, "other", List.of(), List.of()), List.of(), false)));
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(new SetupSnapshotPayload(EPOCH, 0, 0, 0,
            snapshot.requestId(), 1, snapshot.matchSetup(),
            new RosterSetupView(1, null, 2, List.of(), List.of(), List.of(), List.of()), null, List.of(), false)));

        assertEquals(INSTALLED, ClientSetupSnapshotState.accept(snapshot));
        assertNull(ClientSetupSnapshotState.settings());
        ClientRoomState.update(new RoomView(EPOCH, room.roomRevision() + 1, room.mode(), room.stage(), room.surface(),
            new SetupCapabilities(true, false, false, false), 0, 0, 0, 0, List.of(), room.startStatus(), null, null));
        assertNull(ClientSetupSnapshotState.current());
        assertNull(ClientSetupSnapshotState.match());
        assertNull(ClientSetupSnapshotState.roster());
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(snapshot(2)));
        ClientRoomState.clear();
        ClientRoomState.update(ClientBookReferenceStateTest.room(UUID.randomUUID(), null, null));
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(snapshot(3)));
    }

    @Test void rejectsEveryContentConflictAtTheSameRevision() {
        ClientRoomState.update(ClientBookReferenceStateTest.room(EPOCH, null, null));
        var original = snapshot(2);
        assertEquals(INSTALLED, ClientSetupSnapshotState.accept(original));
        var match = original.matchSetup();
        var roster = original.rosterSetup();
        var request = UUID.randomUUID();
        var changedMatch = new MatchSetupView(2, match.roster(), null, 0, 0, 0, 0, 0,
            List.of(), List.of(), List.of(), LocatorBarMode.DOTS, LocatorBarMode.DOTS, false);
        var changedRoster = new RosterSetupView(2, null, 0, List.of(), List.of(), List.of(), List.of());
        var preset = new MatchPresetOptionView("preset", "roster", null, false, false, "", List.of());
        for (var conflict : List.of(
                new SetupSnapshotPayload(EPOCH, 1, 0, 0, request, 2, match, roster, null, List.of(), false),
                new SetupSnapshotPayload(EPOCH, 0, 1, 0, request, 2, match, roster, null, List.of(), false),
                new SetupSnapshotPayload(EPOCH, 0, 0, 1, request, 2, match, roster, null, List.of(), false),
                new SetupSnapshotPayload(EPOCH, 0, 0, 0, request, 2, changedMatch, roster, null, List.of(), false),
                new SetupSnapshotPayload(EPOCH, 0, 0, 0, request, 2, match, changedRoster, null, List.of(), false),
                new SetupSnapshotPayload(EPOCH, 0, 0, 0, request, 2, match, roster, null, List.of(preset), false),
                new SetupSnapshotPayload(EPOCH, 0, 0, 0, request, 2, match, roster, null, List.of(), true))) {
            assertEquals(REJECTED, ClientSetupSnapshotState.accept(conflict));
            assertSame(original, ClientSetupSnapshotState.current());
        }
    }

    @Test void rejectsDifferentSettingsForTheSameMapAndRevision() {
        ClientRoomState.update(ClientBookReferenceStateTest.room(EPOCH, null, null));
        var fixture = snapshot(1);
        var match = new MatchSetupView(1, fixture.matchSetup().roster(), "map", 0, 0, 0, 0, 0,
            List.of(), List.of(), List.of(), LocatorBarMode.DOTS, LocatorBarMode.DOTS, false);
        var settings = new GameSettingsView(1, "map", List.of(), List.of());
        var original = new SetupSnapshotPayload(EPOCH, 0, 0, 0, fixture.requestId(), 1, match,
            fixture.rosterSetup(), settings, List.of(), false);
        var conflict = new SetupSnapshotPayload(EPOCH, 0, 0, 0, UUID.randomUUID(), 1, match,
            fixture.rosterSetup(), new GameSettingsView(2, "map", List.of(), List.of()), List.of(), false);
        assertEquals(INSTALLED, ClientSetupSnapshotState.accept(original));
        assertEquals(REJECTED, ClientSetupSnapshotState.accept(conflict));
        assertSame(settings, ClientSetupSnapshotState.settings());
    }

    private static SetupSnapshotPayload snapshot(long revision) {
        return new SetupSnapshotPayload(EPOCH, 0, 0, 0, UUID.randomUUID(), revision,
            new MatchSetupView(1, new MatchSetupRosterView(null, 0, 0, 0, 0, 0, 0, 0, true), null,
                0, 0, 0, 0, 0, List.of(), List.of(), List.of(), LocatorBarMode.DOTS, LocatorBarMode.DOTS, false),
            new RosterSetupView(1, null, 0, List.of(), List.of(), List.of(), List.of()), null, List.of(), false);
    }
}
