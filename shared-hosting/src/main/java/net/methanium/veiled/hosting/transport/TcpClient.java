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
    /** The caller owns the socket before DNS/connect/handshake can block. */
    public static Socket connect(String host,int port,boolean encrypted,OwnedResources owner) throws IOException {
        Socket tcp=owner.own(new Socket());
        try(var deadline=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("Veiled-TLS-Deadline").factory())) {
            var timeout=deadline.schedule(() -> {
                try {tcp.close();}catch(IOException ignored) { }
            },10,java.util.concurrent.TimeUnit.SECONDS);
            try {
                tcp.connect(new InetSocketAddress(host,port),10_000);
                tcp.setSoTimeout(10_000);tcp.setTcpNoDelay(true);
                if(!encrypted)return tcp;
                var factory=(javax.net.ssl.SSLSocketFactory)javax.net.ssl.SSLSocketFactory.getDefault();
                var tls=owner.own((javax.net.ssl.SSLSocket)factory.createSocket(tcp,host,port,true));
                tls.setUseClientMode(true);tls.setSoTimeout(10_000);
                var parameters=tls.getSSLParameters();parameters.setEndpointIdentificationAlgorithm("HTTPS");tls.setSSLParameters(parameters);
                tls.startHandshake();return tls;
            } finally {timeout.cancel(false);deadline.shutdownNow();}
        } catch(IOException | RuntimeException failure) {
            try{tcp.close();}catch(IOException closing){failure.addSuppressed(closing);}throw failure;
        }
    }
}
