package net.methanium.veiled.relay;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.TlsClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static net.methanium.veiled.hosting.protocol.RelayMessages.*;
import static org.junit.jupiter.api.Assertions.*;

class RelayTransportTest {
    @TempDir Path root;
    @Test void pairsIndependentTlsLegsAndGatesAuthenticatedVoiceOnOwnerEntitlement() throws Exception {
        var configuration=configuration(); SSLContext old=SSLContext.getDefault();
        try {
            SSLContext.setDefault(trust(configuration.certificate()));
            try (var server=new RelayTransportServer(configuration);
                    var owner=TlsClient.connect("localhost",configuration.controlPort());
                    var guest=TlsClient.connect("localhost",configuration.controlPort())) {
                var compatibility=HostingProtocol.compatibility("26.3");
                send(owner,RESERVE,out -> { HostingProtocol.compatibility(out,compatibility); HostingProtocol.text(out,"Host",128); HostingProtocol.text(out,"Map",128); HostingProtocol.text(out,"0".repeat(64),64); });
                var created=read(owner,CREATED).input(); SessionKey key=HostingProtocol.session(created); JoinCode code=JoinCode.parse(HostingProtocol.text(created,4)); HostingProtocol.end(created);
                send(guest,GUEST,out -> {});
                send(guest,LOOKUP,out -> HostingProtocol.text(out,code.value(),4));
                assertFalse(lookup(read(guest,FOUND)).acceptingPlayers(),"Reserved rooms are not joinable");
                send(owner,CREATE,out -> HostingProtocol.session(out,key)); read(owner,CREATED);
                for (int i=0;i<3;i++) {
                    send(guest,LOOKUP,out -> HostingProtocol.text(out,code.value().toLowerCase(Locale.ROOT),4));
                    assertEquals(key,lookup(read(guest,FOUND)).key());
                }
                UUID attempt=UUID.randomUUID();
                send(guest,JOIN,out -> { HostingProtocol.text(out,code.value(),4); HostingProtocol.session(out,key); HostingProtocol.uuid(out,attempt); HostingProtocol.compatibility(out,compatibility); });
                var granted=read(guest,GRANTED).input(); assertEquals(key,HostingProtocol.session(granted)); PeerId peer=new PeerId(HostingProtocol.uuid(granted));
                SecretToken guestTicket=new SecretToken(HostingProtocol.text(granted,43)); VoiceGrant guestVoice=VoiceGrant.read(granted); HostingProtocol.end(granted);
                try (var wrong=TlsClient.connect("localhost",configuration.dataPort())) {
                    attach(wrong,TicketPurpose.HOST_GAME_ATTACH,guestTicket);
                    assertThrows(IOException.class,() -> HostingProtocol.readFrame(wrong.getInputStream()));
                }
                try (var guestData=TlsClient.connect("localhost",configuration.dataPort())) {
                    attach(guestData,TicketPurpose.GUEST_GAME_ATTACH,guestTicket);
                    var invitation=read(owner,OPEN_HOST).input(); assertEquals(key,HostingProtocol.session(invitation)); assertEquals(peer.value(),HostingProtocol.uuid(invitation));
                    SecretToken hostTicket=new SecretToken(HostingProtocol.text(invitation,43)); VoiceGrant hostVoice=VoiceGrant.read(invitation); HostingProtocol.end(invitation);
                    var guestAudio=new ArrayBlockingQueue<byte[]>(4); var hostAudio=new ArrayBlockingQueue<byte[]>(4);
                    var udp=new InetSocketAddress(InetAddress.getLoopbackAddress(),configuration.voicePort());
                    try (var first=new VoiceDatagrams(guestVoice,udp,guestAudio::offer); var second=new VoiceDatagrams(hostVoice,udp,hostAudio::offer);
                            var hostData=TlsClient.connect("localhost",configuration.dataPort())) {
                        first.ready().get(10,TimeUnit.SECONDS); second.ready().get(10,TimeUnit.SECONDS);
                        first.trySend(new byte[]{4,5,6}); assertNull(hostAudio.poll(150,TimeUnit.MILLISECONDS),"Provisional peers cannot send voice");
                        attach(hostData,TicketPurpose.HOST_GAME_ATTACH,hostTicket);
                        read(guestData,STREAM_READY); read(hostData,STREAM_READY);
                        guestData.getOutputStream().write(new byte[]{1,2,3,4});
                        assertArrayEquals(new byte[]{1,2,3,4},hostData.getInputStream().readNBytes(4));
                        hostData.getOutputStream().write(new byte[]{5,6,7});
                        assertArrayEquals(new byte[]{5,6,7},guestData.getInputStream().readNBytes(3));
                        send(owner,PEER_STATE,out -> { HostingProtocol.session(out,key); HostingProtocol.uuid(out,peer.value()); out.writeByte(PeerStage.PLAYING.ordinal()); });
                        // The control heartbeat is an ordered barrier after the entitlement transition.
                        send(owner,HEARTBEAT,out -> {}); read(owner,HEARTBEAT);
                        assertTrue(first.trySend(new byte[]{9,8,7})); assertArrayEquals(new byte[]{9,8,7},hostAudio.poll(2,TimeUnit.SECONDS));
                        assertTrue(second.trySend(new byte[]{6,5})); assertArrayEquals(new byte[]{6,5},guestAudio.poll(2,TimeUnit.SECONDS));
                        owner.close();
                        assertThrows(IOException.class,() -> HostingProtocol.readFrame(guestData.getInputStream()));
                    }
                }
            }
        } finally { SSLContext.setDefault(old); }
    }
    private RelayConfiguration configuration() throws Exception {
        Path store=root.resolve("test.p12");
        String keytool=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool").toString();
        var process=new ProcessBuilder(keytool,"-genkeypair","-alias","test","-keyalg","RSA","-keysize","2048","-validity","1","-dname","CN=localhost",
            "-ext","SAN=dns:localhost","-keystore",store.toString(),"-storetype","PKCS12","-storepass","test-only-password","-keypass","test-only-password","-noprompt").redirectErrorStream(true).start();
        assertTrue(process.waitFor(30,TimeUnit.SECONDS)); assertEquals(0,process.exitValue(),new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        var keys=KeyStore.getInstance("PKCS12"); try (var input=Files.newInputStream(store)) { keys.load(input,"test-only-password".toCharArray()); }
        Path certificate=root.resolve("certificate.pem"),key=root.resolve("key.pem");
        Files.writeString(certificate,pem("CERTIFICATE",keys.getCertificate("test").getEncoded()));
        Files.writeString(key,pem("PRIVATE KEY",keys.getKey("test","test-only-password".toCharArray()).getEncoded()));
        return new RelayConfiguration("127.0.0.1",port(),certificate,key,root.resolve("catalogue"),1,4,port(),port(),port(),4,8);
    }
    private static String pem(String type,byte[] bytes) { return "-----BEGIN "+type+"-----\n"+Base64.getMimeEncoder(64,new byte[]{'\n'}).encodeToString(bytes)+"\n-----END "+type+"-----\n"; }
    private static SSLContext trust(Path certificate) throws Exception {
        var keys=KeyStore.getInstance("PKCS12"); keys.load(null,null);
        try (var input=Files.newInputStream(certificate)) { keys.setCertificateEntry("relay",java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(input)); }
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trust.init(keys);
        var context=SSLContext.getInstance("TLS"); context.init(null,trust.getTrustManagers(),new SecureRandom()); return context;
    }
    private static int port() throws IOException { try (var socket=new ServerSocket(0)) { return socket.getLocalPort(); } }
    private static void send(SSLSocket socket,int kind,IOWriter body) throws IOException { HostingProtocol.writeFrame(socket.getOutputStream(),kind,HostingProtocol.encode(body)); }
    private static RelayFrame read(SSLSocket socket,int kind) throws IOException { var frame=HostingProtocol.readFrame(socket.getInputStream()); assertEquals(kind,frame.kind()); return frame; }
    private static void attach(SSLSocket socket,TicketPurpose purpose,SecretToken token) throws IOException { send(socket,ATTACH,out -> { out.writeByte(purpose.ordinal()); HostingProtocol.text(out,token.wireValue(),43); }); }
    private static SessionDescriptor lookup(RelayFrame frame) throws IOException {
        var in=frame.input(); assertTrue(in.readBoolean()); var key=HostingProtocol.session(in); String name=HostingProtocol.text(in,128),map=HostingProtocol.text(in,128);
        var compatibility=HostingProtocol.compatibility(in); String digest=HostingProtocol.text(in,64); boolean accepting=in.readBoolean(); long expires=in.readLong(); HostingProtocol.end(in);
        return new SessionDescriptor(key,name,compatibility,new JoinReadiness(true,true,true,true,true,true,true),map,digest,accepting,java.time.Instant.ofEpochMilli(expires));
    }
}
