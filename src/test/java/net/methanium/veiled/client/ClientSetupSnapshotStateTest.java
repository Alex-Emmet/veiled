package net.methanium.veiled.client;

import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.*;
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
        assertTrue(ClientSetupSnapshotState.update(newer));
        assertFalse(ClientSetupSnapshotState.update(snapshot(1)));
        var repeated = snapshot(2);
        assertNotEquals(newer.requestId(), repeated.requestId());
        assertFalse(ClientSetupSnapshotState.update(repeated));
        assertSame(newer, ClientSetupSnapshotState.current());
        assertTrue(ClientSetupSnapshotState.update(snapshot(3)));
        ClientSetupSnapshotState.clear();
        assertNull(ClientSetupSnapshotState.current());
    }

    private static SetupSnapshotPayload snapshot(long revision) {
        return new SetupSnapshotPayload(EPOCH, 0, 0, 0, UUID.randomUUID(), revision,
            new MatchSetupView(1, new MatchSetupRosterView(null, 0, 0, 0, 0, 0, 0, 0, true), null,
                0, 0, 0, 0, 0, List.of(), List.of(), List.of(), LocatorBarMode.DOTS, LocatorBarMode.DOTS, false),
            new RosterSetupView(1, null, 0, List.of(), List.of(), List.of(), List.of()), null, List.of(), false);
    }
}
