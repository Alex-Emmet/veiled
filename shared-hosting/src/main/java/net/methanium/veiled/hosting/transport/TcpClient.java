package net.methanium.veiled.hosting.transport;

import java.io.IOException;
import java.net.*;

public final class TcpClient {
    private TcpClient() {}
    public static Socket connect(String host, int port) throws IOException {
        Socket tcp = new Socket();
        try {
            tcp.connect(new InetSocketAddress(host,port),10_000);
            tcp.setSoTimeout(10_000);
            tcp.setTcpNoDelay(true);
            return tcp;
        } catch (IOException | RuntimeException failure) { tcp.close(); throw failure; }
    }
}
