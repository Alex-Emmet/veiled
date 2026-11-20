package net.methanium.veiled.relay;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.SocketAddress;

interface RelayDatagramTransport extends AutoCloseable {
    enum Outcome { COMPLETED, REMOTE_UNREACHABLE }

    Outcome receive(DatagramPacket destination) throws IOException;
    Outcome send(byte[] packet, SocketAddress destination) throws IOException;
    boolean isOpen();
    @Override void close();
}
