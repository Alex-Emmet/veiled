package net.methanium.veiled.client.hosting;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.relay.RelayRejectedException;
import org.junit.jupiter.api.Test;
import static net.methanium.veiled.client.hosting.HostController.CodeState.*;
import static net.methanium.veiled.client.hosting.HostController.State.CLOSED;
import static net.methanium.veiled.client.hosting.HostController.State.INSTALLING;
import static net.methanium.veiled.client.hosting.HostController.State.RUNNING;
import static org.junit.jupiter.api.Assertions.*;

class HostControllerInviteTest {
    private static final JoinCode CODE = JoinCode.parse("H7K2");

    @Test void projectionHidesUnconfirmedAndUnavailableCodes() {
        assertEquals(PREPARING, view(INSTALLING, true, true, CODE, false, false).codeState());
        assertEquals(LAN_ONLY, view(RUNNING, false, true, CODE, false, false).codeState());
        assertEquals(UNAVAILABLE, view(CLOSED, true, true, CODE, false, false).codeState());
        assertEquals(UNAVAILABLE, view(RUNNING, true, false, CODE, false, false).codeState());
        assertEquals(PREPARING, view(RUNNING, true, true, null, false, false).codeState());
        assertEquals(PREPARING, HostController.inviteView(RUNNING, true, true, false, null, false, false, false, false, false).codeState());
        for (var view : new HostController.InviteView[] {
                view(RUNNING, true, true, CODE, true, false),
                view(RUNNING, true, true, CODE, false, true),
                view(RUNNING, true, false, CODE, false, false),
                view(RUNNING, false, true, CODE, false, false) }) {
            assertNull(view.code());
            assertFalse(view.copyable());
        }
        assertEquals(UPDATING, view(RUNNING, true, true, CODE, true, true).codeState());
        assertEquals(UNCONFIRMED, view(RUNNING, true, true, CODE, false, true).codeState());
    }

    @Test void confirmedCodeSurvivesIndependentLanLockAndMapWarning() {
        var view = HostController.inviteView(RUNNING, true, false, true, CODE,
                false, false, true, true, true);
        assertEquals(CONFIRMED, view.codeState());
        assertEquals(CODE, view.code());
        assertTrue(view.copyable());
        assertTrue(view.lanEnabled());
        assertTrue(view.locked());
        assertTrue(view.relayConnected());
        assertTrue(view.mapListingUpdateFailed());
        var replacement = JoinCode.parse("B7K2");
        assertEquals(replacement, view(RUNNING, true, true, replacement, false, false).code());
    }

    @Test void timeoutAndRejectionDoNotRestoreAnUnconfirmedCode() throws Exception {
        var launch = new HostLaunchRequest(UUID.randomUUID(), HostLaunchRequest.LaunchMode.RESUME_PROFILE,
                null, HostLaunchRequest.OverridePolicy.PRESERVE);
        var host = new HostController(launch, null);
        var field = HostController.class.getDeclaredField("regenerationUnconfirmed");
        field.setAccessible(true);
        var rejection = new RelayRejectedException("busy", 0, UUID.randomUUID());

        host.finishRegeneration(false, new CompletionException(rejection));
        assertFalse(field.getBoolean(host));
        assertEquals("hosting.veiled.relay.busy", host.error());
        host.finishRegeneration(false, new CompletionException(new IOException("timeout")));
        assertTrue(field.getBoolean(host));
        assertEquals("hosting.veiled.relay_outcome_unknown", host.error());
        host.finishRegeneration(true, rejection);
        assertTrue(field.getBoolean(host));
        host.finishRegeneration(true, null);
        assertFalse(field.getBoolean(host));
        assertNull(host.error());
    }

    private static HostController.InviteView view(HostController.State state, boolean online,
            boolean connected, JoinCode code, boolean updating, boolean unconfirmed) {
        return HostController.inviteView(state, online, false, connected, code, updating, unconfirmed, false, false, false);
    }
}
