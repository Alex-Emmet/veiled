package net.methanium.veiled.hosting.lan;

import java.net.InetSocketAddress;
import java.util.List;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;

public record LocalSession(SessionDescriptor descriptor,List<InetSocketAddress> endpoints,long receivedAt) {
    public LocalSession { endpoints=List.copyOf(endpoints); }
}
