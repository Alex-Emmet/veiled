package net.methanium.veiled.hosting.protocol;

import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;

import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;
import static org.junit.jupiter.api.Assertions.*;

class RelayControlProtocolTest {
    @Test void envelopeOwnsBodyAndRejectsTrailingData() throws Exception {
        byte[] body={1,2};
        var request=new RelayControlProtocol.Request(UUID.randomUUID(),UUID.randomUUID(),LOOKUP,7,body);
        body[0]=9; request.body()[0]=8;
        var encoded=RelayControlProtocol.encodeRequest(request);
        var decoded=RelayControlProtocol.decodeRequest(new RelayFrame(CONTROL_REQUEST,encoded));
        assertArrayEquals(new byte[]{1,2},decoded.body());
        assertEquals(request.requestId(),decoded.requestId());
        assertEquals(request.operationId(),decoded.operationId());
        assertEquals(7, decoded.ledgerEpoch());
        assertThrows(IOException.class,() -> RelayControlProtocol.decodeRequest(new RelayFrame(CONTROL_REQUEST,Arrays.copyOf(encoded,encoded.length+1))));
    }

    @Test void oversizedLengthsAndUnknownOperationsFailBeforeBodyAllocation() throws Exception {
        var encoded=HostingProtocol.encode(out -> {
            HostingProtocol.uuid(out,UUID.randomUUID()); HostingProtocol.uuid(out,UUID.randomUUID());
            out.writeByte(LOOKUP); out.writeLong(0); out.writeInt(Integer.MAX_VALUE);
        });
        assertThrows(IOException.class,() -> RelayControlProtocol.decodeRequest(new RelayFrame(CONTROL_REQUEST,encoded)));
        encoded[32]=(byte)255;
        assertThrows(IOException.class,() -> RelayControlProtocol.decodeRequest(new RelayFrame(CONTROL_REQUEST,encoded)));
    }

    @Test void rejectionCannotMasqueradeAsSuccessfulResponse() throws Exception {
        var request=new RelayControlProtocol.Request(UUID.randomUUID(),UUID.randomUUID(),REGENERATE,new byte[0]);
        var rejected=new RelayControlProtocol.Response(request.requestId(),request.operationId(),REGENERATE,REJECT,new byte[0],"rate_limited",100);
        var frame=RelayControlProtocol.encodeResponse(rejected);
        assertEquals(REJECT,frame.kind());
        assertEquals("rate_limited",RelayControlProtocol.decodeResponse(frame).rejection());
        assertThrows(IllegalArgumentException.class,() -> new RelayControlProtocol.Response(request.requestId(),request.operationId(),REGENERATE,CODE,new byte[0],"rate_limited",100));
        assertThrows(IllegalArgumentException.class,() -> new RelayControlProtocol.Response(request.requestId(),request.operationId(),REGENERATE,FOUND,new byte[0],null,0));
    }
}
