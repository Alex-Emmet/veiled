package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;

import java.time.Instant;
import java.util.Optional;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.relay.RelayControl;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;

public final class RelayDirectoryClient {
    private RelayDirectoryClient() {}
    public static Optional<SessionDescriptor> lookup(HostingConfiguration config,JoinCode code) throws Exception {
        try (var resources = new net.methanium.veiled.hosting.transport.OwnedResources()) {
            return lookup(config, code, resources);
        }
    }
    public static Optional<SessionDescriptor> lookup(HostingConfiguration config, JoinCode code,
            net.methanium.veiled.hosting.transport.OwnedResources resources) throws Exception {
        if (!config.relayConfigured()) return Optional.empty();
        var control = resources.own(new RelayControl(config.relayHost(), config.relayControlPort(), config.relayTls(), resources, frame -> {}, () -> {}));
            control.send(GUEST,out -> HostingProtocol.text(out,HostingProtocol.RELAY,128));
            var reply=control.request(LOOKUP,FOUND,out -> HostingProtocol.text(out,code.value(),4)); var in=reply.input();
            if (!in.readBoolean()) { HostingProtocol.end(in); return Optional.empty(); }
            var key=HostingProtocol.session(in); String host=HostingProtocol.text(in,128),map=HostingProtocol.text(in,128);
            var compatibility=HostingProtocol.compatibility(in); String digest=HostingProtocol.text(in,64);
            boolean accepting=in.readBoolean(); Instant expiry=Instant.ofEpochMilli(in.readLong()); HostingProtocol.end(in);
            return Optional.of(new SessionDescriptor(key,host,compatibility,new JoinReadiness(true,true,true,true,true,true,true),map,digest,accepting,expiry));
    }
}
