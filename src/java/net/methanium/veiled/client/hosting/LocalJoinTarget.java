package net.methanium.veiled.client.hosting;

import java.net.InetSocketAddress;
import java.util.List;
import net.methanium.veiled.hosting.lan.LocalSession;

public sealed interface LocalJoinTarget {
    String key();
    String displayName();
    List<InetSocketAddress> endpoints();

    record Managed(LocalSession session) implements LocalJoinTarget {
        @Override public String key() { return "managed:" + session.descriptor().key(); }
        @Override public String displayName() { return session.descriptor().hostDisplayName() + " / " + session.descriptor().mapDisplayName(); }
        @Override public List<InetSocketAddress> endpoints() { return session.endpoints(); }
    }
    record Dedicated(String key, String displayName, List<InetSocketAddress> endpoints, int protocol) implements LocalJoinTarget {
        public Dedicated { endpoints = List.copyOf(endpoints); }
    }
}
