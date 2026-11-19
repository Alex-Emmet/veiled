package net.methanium.veiled.hosting.protocol.voice;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.security.SecureRandom;
import java.util.*;

public record VoiceGrant(UUID association, SessionKey session, PeerId peer, byte[] uplinkKey, byte[] downlinkKey) {
    public VoiceGrant {
        Objects.requireNonNull(association); Objects.requireNonNull(session); Objects.requireNonNull(peer);
        uplinkKey = uplinkKey.clone(); downlinkKey = downlinkKey.clone();
        if (uplinkKey.length != 32 || downlinkKey.length != 32 || Arrays.equals(uplinkKey, downlinkKey)) throw new IllegalArgumentException("Invalid voice keys");
    }
    @Override public byte[] uplinkKey() { return uplinkKey.clone(); }
    @Override public byte[] downlinkKey() { return downlinkKey.clone(); }
    @Override public String toString() { return "VoiceGrant[redacted]"; }
    public static VoiceGrant generate(SessionKey session, PeerId peer, SecureRandom random) {
        byte[] up = new byte[32], down = new byte[32]; random.nextBytes(up); random.nextBytes(down);
        return new VoiceGrant(UUID.randomUUID(),session,peer,up,down);
    }
    public void write(DataOutput out) throws IOException {
        HostingProtocol.uuid(out, association); HostingProtocol.session(out,session); HostingProtocol.uuid(out,peer.value());
        out.write(uplinkKey); out.write(downlinkKey);
    }
    public static VoiceGrant read(DataInput in) throws IOException {
        UUID id = HostingProtocol.uuid(in); SessionKey key = HostingProtocol.session(in); PeerId peer = new PeerId(HostingProtocol.uuid(in));
        byte[] up = new byte[32],down = new byte[32]; in.readFully(up); in.readFully(down);
        return new VoiceGrant(id,key,peer,up,down);
    }
}
