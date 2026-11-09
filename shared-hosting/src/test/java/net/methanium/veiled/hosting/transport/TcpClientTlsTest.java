package net.methanium.veiled.hosting.transport;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.net.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TcpClientTlsTest {
    @TempDir Path directory;

    @Test void authenticatesTrustedHostnameAndRejectsUntrustedOrWrongHostname() throws Exception {
        Path key=directory.resolve("server.p12");
        var generator=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
            "-genkeypair","-alias","test","-keyalg","RSA","-keysize","2048","-storetype","PKCS12",
            "-keystore",key.toString(),"-storepass","test-password","-keypass","test-password",
            "-dname","CN=localhost","-ext","SAN=dns:localhost","-validity","1","-noprompt")
            .redirectErrorStream(true).redirectOutput(directory.resolve("keytool.log").toFile()).start();
        assertTrue(generator.waitFor(30,TimeUnit.SECONDS));
        assertEquals(0,generator.exitValue());
        var store=KeyStore.getInstance("PKCS12");
        try(var input=Files.newInputStream(key)){store.load(input,"test-password".toCharArray());}
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,"test-password".toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trust.init(store);
        var trusted=SSLContext.getInstance("TLS");trusted.init(keys.getKeyManagers(),trust.getTrustManagers(),null);
        var empty=KeyStore.getInstance("PKCS12");empty.load(null,null);trust.init(empty);
        var untrusted=SSLContext.getInstance("TLS");untrusted.init(null,trust.getTrustManagers(),null);
        var previous=SSLContext.getDefault();
        try {
            SSLContext.setDefault(trusted);
            exchange(trusted,"localhost",true);
            exchange(trusted,"127.0.0.1",false);
            SSLContext.setDefault(untrusted);
            exchange(trusted,"localhost",false);
        } finally {SSLContext.setDefault(previous);}
    }
    private void exchange(SSLContext serverContext,String hostname,boolean accepted) throws Exception {
        try(var listener=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket(0,1,InetAddress.getLoopbackAddress());
                var worker=Executors.newSingleThreadExecutor();var owner=new OwnedResources()) {
            listener.setSoTimeout(5000);
            var reached=new java.util.concurrent.atomic.AtomicBoolean();
            var peer=worker.submit(() -> {
                try(var socket=(SSLSocket)listener.accept()) {
                    reached.set(true);
                    socket.setSoTimeout(5000);socket.startHandshake();socket.getOutputStream().write(42);
                } catch(IOException rejected) {if(accepted)throw new RuntimeException(rejected);}
            });
            if(accepted) {
                try(var socket=TcpClient.connect(hostname,listener.getLocalPort(),true,owner)) {
                    assertInstanceOf(SSLSocket.class,socket);
                    assertEquals(42,socket.getInputStream().read());
                }
            } else assertThrows(IOException.class,() -> TcpClient.connect(hostname,listener.getLocalPort(),true,owner));
            peer.get(10,TimeUnit.SECONDS);
            assertTrue(reached.get(),"Rejection must occur during TLS authentication, not TCP connection setup");
        }
    }
    @Test void closingOwnerCancelsPendingHandshakeWithoutWaitingForDeadline() throws Exception {
        try(var listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
                var worker=Executors.newSingleThreadExecutor();var owner=new OwnedResources()) {
            var connection=worker.submit(() -> TcpClient.connect("localhost",listener.getLocalPort(),true,owner));
            listener.setSoTimeout(5000);
            try(var peer=listener.accept()) {
                owner.close();
                assertThrows(ExecutionException.class,() -> connection.get(2,TimeUnit.SECONDS));
            }
        }
    }
}
