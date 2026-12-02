package net.methanium.veiled.hosting.protocol;

import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.voice.VoiceCipher;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceCipherTest {
    private final VoiceGrant grant=VoiceGrant.generate(new SessionKey(new HostedSessionId(UUID.randomUUID()),7),new PeerId(UUID.randomUUID()),new SecureRandom());

    @Test void sequenceExhaustionRemainsTerminalForTheExactAssociation() throws Exception {
        var exhausted = new VoiceCipher(grant, true);
        var sequence = VoiceCipher.class.getDeclaredField("sequence");
        sequence.setAccessible(true);
        ((java.util.concurrent.atomic.AtomicLong) sequence.get(exhausted)).set(Long.MAX_VALUE);
        assertArrayEquals(new byte[] {1}, new VoiceCipher(grant, false).open(exhausted.seal(new byte[] {1})));
        assertThrows(VoiceCipher.SequenceExhaustedException.class, () -> exhausted.seal(new byte[] {2}));
        assertThrows(VoiceCipher.SequenceExhaustedException.class, () -> exhausted.seal(new byte[] {3}));
        var other = VoiceGrant.generate(grant.session(), grant.peer(), new SecureRandom());
        assertArrayEquals(new byte[] {4}, new VoiceCipher(other, false).open(new VoiceCipher(other, true).seal(new byte[] {4})));
    }

    @Test void authenticatesOpaquePayloadAndEveryEnvelopeField() throws Exception {
        var client=new VoiceCipher(grant,false); byte[] message={1,2,3,4}; byte[] packet=client.seal(message);
        assertEquals(VoiceCipher.HEADER_BYTES+16+message.length,packet.length);
        assertEquals(grant.association(),VoiceCipher.association(packet));
        assertArrayEquals(message,new VoiceCipher(grant,true).open(packet));
        for (int i=0;i<packet.length;i++) {
            byte[] altered=packet.clone(); altered[i]^=1;
            assertThrows(IOException.class,() -> new VoiceCipher(grant,true).open(altered),"byte "+i);
        }
        assertThrows(IOException.class,() -> client.open(packet),"A packet from the wrong direction must fail");
        var other=VoiceGrant.generate(grant.session(),grant.peer(),new SecureRandom());
        assertThrows(IOException.class,() -> new VoiceCipher(other,true).open(packet));
    }
    @Test void allowsReorderingButRejectsReplayAndOldPackets() throws Exception {
        var sender=new VoiceCipher(grant,false); var receiver=new VoiceCipher(grant,true);
        var packets=new ArrayList<byte[]>();
        for (int i=0;i<100;i++) packets.add(sender.seal(new byte[]{(byte)i}));
        assertArrayEquals(new byte[]{2},receiver.open(packets.get(2)));
        assertArrayEquals(new byte[]{0},receiver.open(packets.get(0)));
        assertArrayEquals(new byte[]{1},receiver.open(packets.get(1)));
        assertThrows(IOException.class,() -> receiver.open(packets.get(1)));
        receiver.open(packets.get(99));
        assertThrows(IOException.class,() -> receiver.open(packets.get(3)));
        assertArrayEquals(new byte[]{98},receiver.open(packets.get(98)));
    }
    @Test void failedAuthenticationCannotAdvanceTheReplayWindow() throws Exception {
        var sender=new VoiceCipher(grant,false); var receiver=new VoiceCipher(grant,true);
        byte[] packet=sender.seal(new byte[]{9}); byte[] altered=packet.clone(); altered[VoiceCipher.HEADER_BYTES-1]=(byte)127;
        assertThrows(IOException.class,() -> receiver.open(altered));
        assertArrayEquals(new byte[]{9},receiver.open(packet));
        assertThrows(IOException.class,() -> sender.seal(new byte[VoiceCipher.MAX_PAYLOAD+1]));
        assertEquals("VoiceGrant[redacted]",grant.toString());
    }
}
