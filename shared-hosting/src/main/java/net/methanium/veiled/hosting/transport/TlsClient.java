package net.methanium.veiled.hosting.transport;

import java.io.IOException;
import java.net.*;
import javax.net.ssl.*;

public final class TlsClient {
    private TlsClient() {}
    public static SSLSocket connect(String host, int port) throws IOException {
        Socket tcp = new Socket();
        try {
            tcp.connect(new InetSocketAddress(host,port),10_000);
            SSLSocket socket = (SSLSocket) ((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(tcp,host,port,true);
            var parameters = socket.getSSLParameters(); parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters); socket.setSoTimeout(10_000); socket.startHandshake();
            socket.setTcpNoDelay(true);
            return socket;
        } catch (IOException | RuntimeException failure) { tcp.close(); throw failure; }
    }
}
