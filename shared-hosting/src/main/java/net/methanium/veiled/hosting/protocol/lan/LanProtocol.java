package net.methanium.veiled.hosting.protocol.lan;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.time.Instant;
import java.util.UUID;

public final class LanProtocol {
    public static final String GROUP="239.255.86.31";
    public static final int PORT=24463, MAX_BYTES=1400, PROBE_BYTES=1200;
    public static final int ANNOUNCE=21, QUERY=22, REPLY=23;
    private LanProtocol() {}
    public static byte[] announcement(int kind,SessionDescriptor descriptor,int gamePort,int probePort,UUID nonce) throws IOException {
        return frame(kind,HostingProtocol.encode(out -> {
            HostingProtocol.session(out,descriptor.key()); out.writeShort(gamePort); out.writeShort(probePort);
            HostingProtocol.compatibility(out,descriptor.compatibility()); HostingProtocol.text(out,descriptor.hostDisplayName(),128);
            HostingProtocol.text(out,descriptor.mapDisplayName(),128); HostingProtocol.text(out,descriptor.archiveSha256(),64);
            out.writeBoolean(descriptor.acceptingPlayers()); if (kind==REPLY) HostingProtocol.uuid(out,nonce);
        }));
    }
    public static byte[] query(SessionKey key,UUID nonce) throws IOException {
        byte[] body=HostingProtocol.encode(out -> { HostingProtocol.session(out,key); HostingProtocol.uuid(out,nonce); });
        return frame(QUERY,java.util.Arrays.copyOf(body,PROBE_BYTES-8));
    }
    private static byte[] frame(int kind,byte[] body) throws IOException {
        var bytes=new ByteArrayOutputStream(); HostingProtocol.writeFrame(bytes,kind,body);
        if (bytes.size()>MAX_BYTES) throw new IOException("LAN datagram limit"); return bytes.toByteArray();
    }
    public static RelayFrame decode(byte[] bytes) throws IOException {
        if (bytes.length>MAX_BYTES) throw new IOException("LAN datagram limit");
        var input=new ByteArrayInputStream(bytes); RelayFrame frame=HostingProtocol.readFrame(input);
        if (input.available()!=0 || frame.kind()!=ANNOUNCE && frame.kind()!=QUERY && frame.kind()!=REPLY) throw new IOException("Unsupported LAN packet");
        return frame;
    }
    public static LanSessionPacket session(RelayFrame frame) throws IOException {
        var in=frame.input(); SessionKey key=HostingProtocol.session(in); int game=in.readUnsignedShort(),probe=in.readUnsignedShort();
        var compatibility=HostingProtocol.compatibility(in); String host=HostingProtocol.text(in,128),map=HostingProtocol.text(in,128),digest=HostingProtocol.text(in,64);
        boolean accepting=in.readBoolean(); UUID nonce=frame.kind()==REPLY?HostingProtocol.uuid(in):null; HostingProtocol.end(in);
        if (game==0 || probe==0) throw new IOException("Invalid LAN endpoint");
        return new LanSessionPacket(new SessionDescriptor(key,host,compatibility,new JoinReadiness(true,true,true,true,true,false,false),map,digest,accepting,Instant.now().plusSeconds(6)),game,probe,nonce);
    }
}
