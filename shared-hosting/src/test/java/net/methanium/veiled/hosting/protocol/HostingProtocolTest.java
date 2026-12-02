package net.methanium.veiled.hosting.protocol;

import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.lan.LanProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HostingProtocolTest {
    @Test void terminalFrameLeavesCoalescedRawBytesUntouched() throws Exception {
        var bytes=new ByteArrayOutputStream(); HostingProtocol.writeFrame(bytes,RelayMessages.STREAM_READY,new byte[0]); bytes.write(new byte[]{0,1,2,3});
        var fragmented=new FilterInputStream(new ByteArrayInputStream(bytes.toByteArray())) {
            @Override public int read(byte[] into,int offset,int length) throws IOException { return super.read(into,offset,Math.min(1,length)); }
        };
        assertEquals(RelayMessages.STREAM_READY,HostingProtocol.readFrame(fragmented).kind());
        assertArrayEquals(new byte[]{0,1,2,3},fragmented.readAllBytes());
    }
    @Test void lanMessagesRequireCanonicalBoundedFieldsAndPreserveTheSession() throws Exception {
        var key=new SessionKey(new HostedSessionId(UUID.randomUUID()),8);
        var descriptor=new SessionDescriptor(key,"Host",HostingProtocol.compatibility("26.3"),new JoinReadiness(true,true,true,true,true,false,false),"Map","0".repeat(64),true,Instant.now());
        UUID nonce=UUID.randomUUID();
        byte[] reply=LanProtocol.announcement(LanProtocol.REPLY,descriptor,25565,24463,nonce);
        var decoded=LanProtocol.session(LanProtocol.decode(reply));
        assertEquals(key,decoded.descriptor().key()); assertEquals(nonce,decoded.nonce()); assertEquals(25565,decoded.gamePort());
        assertEquals(LanProtocol.PROBE_BYTES,LanProtocol.query(key,nonce).length);
        byte[] trailing=Arrays.copyOf(reply,reply.length+1);
        assertThrows(IOException.class,() -> LanProtocol.decode(trailing));
        assertThrows(IOException.class,() -> LanProtocol.decode(new byte[LanProtocol.MAX_BYTES+1]));
    }
}
