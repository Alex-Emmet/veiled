package net.methanium.veiled.hosting.protocol.relay;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;

public record RelayFrame(int kind, byte[] body) {
    public RelayFrame { body = body.clone(); }
    @Override public byte[] body() { return body.clone(); }
    public DataInputStream input() { return new DataInputStream(new ByteArrayInputStream(body)); }
    @Override public String toString() { return "RelayFrame[kind=" + kind + "]"; }
}
