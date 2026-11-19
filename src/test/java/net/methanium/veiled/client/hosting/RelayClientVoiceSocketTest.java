package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.voice.VoiceDatagrams;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.net.*;
import java.security.SecureRandom;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RelayClientVoiceSocketTest {
    @Test void replacementWrapperDoesNotCloseAttemptOwnedTransport() throws Exception {
        var session=new SessionKey(new HostedSessionId(UUID.randomUUID()),0);
        var grant=VoiceGrant.generate(session,new PeerId(UUID.randomUUID()),new SecureRandom());
        try (var relay=new DatagramSocket(0,InetAddress.getLoopbackAddress());
                var transport=new VoiceDatagrams(grant,new InetSocketAddress(InetAddress.getLoopbackAddress(),relay.getLocalPort()),bytes -> {})) {
            var first=new RelayClientVoiceSocket(transport);
            first.open(); first.close();
            assertTrue(first.isClosed());
            assertEquals(VoiceDatagrams.SendOutcome.NOT_READY,transport.trySend(new byte[]{1}));
            try (var replacement=new RelayClientVoiceSocket(transport)) {
                replacement.open();
                assertFalse(replacement.isClosed());
            }
            assertEquals(VoiceDatagrams.SendOutcome.NOT_READY,transport.trySend(new byte[]{1}));
            transport.close();
            assertEquals(VoiceDatagrams.SendOutcome.CLOSED,transport.trySend(new byte[]{1}));
        }
    }
}
