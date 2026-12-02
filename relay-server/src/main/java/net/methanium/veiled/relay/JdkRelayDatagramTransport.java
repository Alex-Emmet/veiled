package net.methanium.veiled.relay;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.SocketAddress;
import java.net.SocketException;

final class JdkRelayDatagramTransport implements RelayDatagramTransport {
    private final DatagramSocket socket;

    JdkRelayDatagramTransport(InetSocketAddress address) throws SocketException {
        socket = new DatagramSocket(address);
    }

    InetSocketAddress localAddress() { return (InetSocketAddress) socket.getLocalSocketAddress(); }

    @Override public Outcome receive(DatagramPacket destination) throws IOException {
        try {
            socket.receive(destination);
            return Outcome.COMPLETED;
        } catch (PortUnreachableException advisory) {
            if (socket.isClosed()) throw advisory;
            return Outcome.REMOTE_UNREACHABLE;
        }
    }

    @Override public Outcome send(byte[] packet, SocketAddress destination) throws IOException {
        try {
            socket.send(new DatagramPacket(packet, packet.length, destination));
            return Outcome.COMPLETED;
        } catch (PortUnreachableException advisory) {
            if (socket.isClosed()) throw advisory;
            return Outcome.REMOTE_UNREACHABLE;
        }
    }

    @Override public boolean isOpen() { return !socket.isClosed(); }
    @Override public void close() { socket.close(); }
}
