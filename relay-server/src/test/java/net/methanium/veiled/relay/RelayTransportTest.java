package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.IOWriter;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.admission.PeerStage;
import net.methanium.veiled.hosting.protocol.admission.SecretToken;
import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.voice.VoiceDatagrams;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.TcpClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;
import static org.junit.jupiter.api.Assertions.*;

class RelayTransportTest {
    @TempDir Path root;

    @Test void tlsConfigurationRejectsInvalidValuesAndSelectsTheListenerFactory() throws Exception {
        Path configuration = root.resolve("relay.properties");
        String settings = """
            bindAddress=127.0.0.1
            port=%d
            catalogueRoot=catalogue
            contentWorkers=1
            contentQueue=4
            controlPort=%d
            dataPort=%d
            voicePort=%d
            maxRooms=4
            maxPeers=8
            """.formatted(8080, 25570, 25571, 25572);
        Files.writeString(configuration, settings);
        assertFalse(RelayConfiguration.load(configuration).tls());
        Files.writeString(configuration, settings + "tls=treu\n");
        assertThrows(IOException.class, () -> RelayConfiguration.load(configuration));
        Files.writeString(configuration, settings + "tls=true\n");
        try (var server = new RelayTransportServer(RelayConfiguration.load(configuration), 0, 0, 0, JdkRelayDatagramTransport::new)) {
            var listener = RelayTransportServer.class.getDeclaredField("controlListener");
            listener.setAccessible(true);
            assertInstanceOf(javax.net.ssl.SSLServerSocket.class, listener.get(server));
        }
    }

    @Test void remoteUnreachableAdvisoryDoesNotStopTheSharedListener() throws Exception {
        var configuration = new RelayConfiguration("127.0.0.1", 8080, root.resolve("catalogue"), 1, 4,
            25570, 25571, 25572, 4, 8);
        var continuedReceiving = new CountDownLatch(1);
        try (var server = new RelayTransportServer(configuration, 0, 0, 0, address -> {
            var udp = new JdkRelayDatagramTransport(address);
            return new RelayDatagramTransport() {
                private boolean first = true;

                @Override public Outcome receive(DatagramPacket packet) throws IOException {
                    if (first) {
                        first = false;
                        return Outcome.REMOTE_UNREACHABLE;
                    }
                    continuedReceiving.countDown();
                    return udp.receive(packet);
                }

                @Override public Outcome send(byte[] payload, SocketAddress destination) throws IOException {
                    return udp.send(payload, destination);
                }

                @Override public boolean isOpen() { return udp.isOpen(); }
                @Override public void close() { udp.close(); }
            };
        })) {
            assertTrue(continuedReceiving.await(3, TimeUnit.SECONDS));
            assertTrue(server.ready());
            assertFalse(server.termination().toCompletableFuture().isDone());
        }
    }

    @Test void mandatoryListenerAndVoiceFailureAreObservableToTheSupervisor() throws Exception {
        for (boolean udp : new boolean[]{false,true}) {
            var configuration = new RelayConfiguration("127.0.0.1", 8080, root.resolve("catalogue"), 1, 4,
                25570, 25571, 25572, 4, 8);
            var datagrams = new java.util.concurrent.atomic.AtomicReference<RelayDatagramTransport>();
            try (var server = new RelayTransportServer(configuration, 0, 0, 0, address -> {
                var transport = new JdkRelayDatagramTransport(address);
                datagrams.set(transport);
                return transport;
            })) {
                assertTrue(server.ready());
                if (udp) {
                    datagrams.get().close();
                } else {
                    var listener=RelayTransportServer.class.getDeclaredField("controlListener"); listener.setAccessible(true);
                    ((ServerSocket)listener.get(server)).close();
                }
                assertThrows(ExecutionException.class,() -> server.termination().toCompletableFuture().get(3,TimeUnit.SECONDS));
                assertFalse(server.ready());
            }
        }
    }
    @Test void pairsIndependentTcpLegsAndGatesAuthenticatedVoiceOnOwnerEntitlement() throws Exception {
        var options = new Properties();
        options.setProperty("controlMutationOutcomes", "32");
        var configuration = new RelayConfiguration("127.0.0.1", 8080, root.resolve("catalogue"), 1, 4,
            25570, 25571, 25572, 4, 8, RelayTransportPolicy.load(options));
        var voiceAddress = new java.util.concurrent.atomic.AtomicReference<InetSocketAddress>();
        try (var server = new RelayTransportServer(configuration, 0, 0, 0, address -> {
                    var transport = new JdkRelayDatagramTransport(address);
                    voiceAddress.set(transport.localAddress());
                    return transport;
                });
                var owner=TcpClient.connect(server.controlAddress().getHostString(), server.controlAddress().getPort());
                var guest=TcpClient.connect(server.controlAddress().getHostString(), server.controlAddress().getPort())) {
            var compatibility=HostingProtocol.compatibility("26.3");
            send(owner,HOST,out -> {});
            send(owner,RESERVE,out -> { HostingProtocol.compatibility(out,compatibility); HostingProtocol.text(out,"Host",128); HostingProtocol.text(out,"Map",128); HostingProtocol.text(out,"0".repeat(64),64); });
            var created = read(owner, CREATED).input();
            SessionKey key = HostingProtocol.session(created);
            JoinCode code = JoinCode.parse(HostingProtocol.text(created, 4));
            assertEquals(8, created.readUnsignedByte());
            HostingProtocol.end(created);
            send(guest,GUEST,out -> {});
            send(guest,LOOKUP,out -> HostingProtocol.text(out,code.value(),4));
            assertFalse(lookup(read(guest,FOUND)).acceptingPlayers(),"Reserved rooms are not joinable");
            send(owner,CREATE,out -> HostingProtocol.session(out,key)); read(owner,CREATED);
            UUID update=UUID.randomUUID();
            byte[] updated=HostingProtocol.encode(out -> {
                HostingProtocol.session(out,key);out.writeLong(2);HostingProtocol.text(out,"Updated map",128);HostingProtocol.text(out,"a".repeat(64),64);
            });
            request(owner,update,UPDATE_ROOM_MAP,updated);
            assertEquals(2,read(owner,ROOM_MAP_UPDATED).input().readLong());
            request(owner,update,UPDATE_ROOM_MAP,updated);
            assertEquals(2,read(owner,ROOM_MAP_UPDATED).input().readLong());
            send(guest,LOOKUP,out -> HostingProtocol.text(out,code.value(),4));
            var advertised=lookup(read(guest,FOUND));
            assertEquals("Updated map",advertised.mapDisplayName());assertEquals("a".repeat(64),advertised.archiveSha256());
            send(owner,HEARTBEAT,out -> {});read(owner,HEARTBEAT);
            for (int i=0;i<3;i++) {
                send(guest,LOOKUP,out -> HostingProtocol.text(out,code.value().toLowerCase(Locale.ROOT),4));
                assertEquals(key,lookup(read(guest,FOUND)).key());
            }
            UUID attempt=UUID.randomUUID();
            send(guest,JOIN,out -> { HostingProtocol.text(out,code.value(),4); HostingProtocol.session(out,key); HostingProtocol.uuid(out,attempt); HostingProtocol.compatibility(out,compatibility); });
            var granted=read(guest,GRANTED).input(); assertEquals(key,HostingProtocol.session(granted)); PeerId peer=new PeerId(HostingProtocol.uuid(granted));
            SecretToken guestTicket=new SecretToken(HostingProtocol.text(granted,43)); VoiceGrant guestVoice=VoiceGrant.read(granted); HostingProtocol.end(granted);
            try (var wrong=TcpClient.connect(server.dataAddress().getHostString(), server.dataAddress().getPort())) {
                attach(wrong,TicketPurpose.HOST_GAME_ATTACH,guestTicket);
                assertThrows(IOException.class,() -> HostingProtocol.readFrame(wrong.getInputStream()));
            }
            try (var guestData=TcpClient.connect(server.dataAddress().getHostString(), server.dataAddress().getPort())) {
                attach(guestData,TicketPurpose.GUEST_GAME_ATTACH,guestTicket);
                var invitation=read(owner,OPEN_HOST).input(); assertEquals(key,HostingProtocol.session(invitation)); assertEquals(peer.value(),HostingProtocol.uuid(invitation));
                SecretToken hostTicket=new SecretToken(HostingProtocol.text(invitation,43)); VoiceGrant hostVoice=VoiceGrant.read(invitation); HostingProtocol.end(invitation);
                var guestAudio=new ArrayBlockingQueue<byte[]>(4); var hostAudio=new ArrayBlockingQueue<byte[]>(4);
                var udp=voiceAddress.get();
                try (var first=new VoiceDatagrams(guestVoice,udp,guestAudio::offer); var second=new VoiceDatagrams(hostVoice,udp,hostAudio::offer);
                        var hostData=TcpClient.connect(server.dataAddress().getHostString(), server.dataAddress().getPort())) {
                    first.ready().get(10,TimeUnit.SECONDS); second.ready().get(10,TimeUnit.SECONDS);
                    first.trySend(new byte[]{4,5,6}); assertNull(hostAudio.poll(150,TimeUnit.MILLISECONDS),"Provisional peers cannot send voice");
                    attach(hostData,TicketPurpose.HOST_GAME_ATTACH,hostTicket);
                    read(guestData,STREAM_READY); read(hostData,STREAM_READY);
                    guestData.getOutputStream().write(new byte[]{1,2,3,4});
                    assertArrayEquals(new byte[]{1,2,3,4},hostData.getInputStream().readNBytes(4));
                    hostData.getOutputStream().write(new byte[]{5,6,7});
                    assertArrayEquals(new byte[]{5,6,7},guestData.getInputStream().readNBytes(3));
                    UUID regeneration=UUID.randomUUID();
                    var regenerateBody=HostingProtocol.encode(out -> HostingProtocol.session(out,key));
                    request(owner,regeneration,REGENERATE,regenerateBody);
                    var regenerated=read(owner,CODE);
                    request(owner,regeneration,REGENERATE,regenerateBody);
                    assertArrayEquals(regenerated.body(),read(owner,CODE).body(),"Retry returns the same code without another mutation");
                    for (int i=1;i<configuration.transportPolicy().regenerationsPerMinute();i++) {
                        send(owner,REGENERATE,out -> HostingProtocol.session(out,key)); read(owner,CODE);
                    }
                    send(owner,REGENERATE,out -> HostingProtocol.session(out,key));
                    var rejected=RelayControlProtocol.decodeResponse(HostingProtocol.readFrame(owner.getInputStream()));
                    assertEquals("rate_limited",rejected.rejection());
                    assertTrue(rejected.retryAfterMillis()>0);
                    guestData.getOutputStream().write(new byte[]{8,9});
                    assertArrayEquals(new byte[]{8,9},hostData.getInputStream().readNBytes(2),"Cooldown rejection preserves existing streams");
                    send(owner,PEER_STATE,out -> { HostingProtocol.session(out,key); HostingProtocol.uuid(out,peer.value()); out.writeByte(PeerStage.PLAYING.ordinal()); });
                    // The control heartbeat is an ordered barrier after the entitlement transition.
                    send(owner,HEARTBEAT,out -> {}); read(owner,HEARTBEAT);
                    assertEquals(VoiceDatagrams.SendOutcome.ACCEPTED,first.trySend(new byte[]{9,8,7})); assertArrayEquals(new byte[]{9,8,7},hostAudio.poll(2,TimeUnit.SECONDS));
                    assertEquals(VoiceDatagrams.SendOutcome.ACCEPTED,second.trySend(new byte[]{6,5})); assertArrayEquals(new byte[]{6,5},guestAudio.poll(2,TimeUnit.SECONDS));
                    byte[] lock = HostingProtocol.encode(out -> { HostingProtocol.session(out, key); out.writeBoolean(true); });
                    int occupied = 4 + configuration.transportPolicy().regenerationsPerMinute();
                    for (int i = occupied; i < configuration.transportPolicy().controlMutationOutcomes(); i++) {
                        request(owner, UUID.randomUUID(), LOCK, lock);
                        assertTrue(read(owner, LOCKED).input().readBoolean());
                    }
                    request(owner, regeneration, REGENERATE, regenerateBody);
                    assertArrayEquals(regenerated.body(), read(owner, CODE).body());
                    var newLock = UUID.randomUUID();
                    request(owner, newLock, LOCK, lock);
                    assertEquals("refresh_required", RelayControlProtocol.decodeResponse(
                        HostingProtocol.readFrame(owner.getInputStream())).rejection());

                    UUID refresh = UUID.randomUUID();
                    request(owner, refresh, REFRESH_CONTROL, new byte[0]);
                    assertEquals(1, read(owner, CONTROL_REFRESHED).input().readLong());
                    request(owner, refresh, REFRESH_CONTROL, new byte[0]);
                    assertEquals(1, read(owner, CONTROL_REFRESHED).input().readLong());
                    request(owner, regeneration, REGENERATE, regenerateBody);
                    assertEquals("stale_ledger_epoch", RelayControlProtocol.decodeResponse(
                        HostingProtocol.readFrame(owner.getInputStream())).rejection());
                    request(owner, newLock, LOCK, 1, lock);
                    assertTrue(read(owner, LOCKED).input().readBoolean());
                    guestData.getOutputStream().write(42);
                    assertEquals(42, hostData.getInputStream().read());
                    assertEquals(VoiceDatagrams.SendOutcome.ACCEPTED, first.trySend(new byte[]{5}));
                    assertArrayEquals(new byte[]{5}, hostAudio.poll(2, TimeUnit.SECONDS));
                    owner.close();
                    assertThrows(IOException.class,() -> HostingProtocol.readFrame(guestData.getInputStream()));
                }
            }
        }
    }
    private static void send(Socket socket,int kind,IOWriter body) throws IOException {
        if (kind==HOST || kind==GUEST) HostingProtocol.writeFrame(socket.getOutputStream(),kind,HostingProtocol.encode(out -> HostingProtocol.text(out,HostingProtocol.RELAY,128)));
        else if (Set.of(RESERVE,CREATE,LOOKUP,JOIN,REGENERATE,LOCK,UPDATE_ROOM_MAP).contains(kind)) request(socket,UUID.randomUUID(),kind,HostingProtocol.encode(body));
        else HostingProtocol.writeFrame(socket.getOutputStream(),kind,HostingProtocol.encode(body));
    }
    private static void request(Socket socket,UUID operation,int kind,byte[] body) throws IOException {
        request(socket, operation, kind, 0, body);
    }
    private static void request(Socket socket, UUID operation, int kind, long epoch, byte[] body) throws IOException {
        HostingProtocol.writeFrame(socket.getOutputStream(),CONTROL_REQUEST,RelayControlProtocol.encodeRequest(
            new RelayControlProtocol.Request(UUID.randomUUID(),operation,kind,epoch,body)));
    }
    private static RelayFrame read(Socket socket,int kind) throws IOException {
        var frame=HostingProtocol.readFrame(socket.getInputStream());
        if (frame.kind()==CONTROL_RESPONSE || frame.kind()==REJECT) {
            var response=RelayControlProtocol.decodeResponse(frame); assertNull(response.rejection());
            frame=new RelayFrame(response.kind(),response.body());
        }
        assertEquals(kind,frame.kind()); return frame;
    }
    private static void attach(Socket socket,TicketPurpose purpose,SecretToken token) throws IOException { send(socket,ATTACH,out -> { out.writeByte(purpose.ordinal()); HostingProtocol.text(out,token.wireValue(),43); }); }
    private static SessionDescriptor lookup(RelayFrame frame) throws IOException {
        var in=frame.input(); assertTrue(in.readBoolean()); var key=HostingProtocol.session(in); String name=HostingProtocol.text(in,128),map=HostingProtocol.text(in,128);
        var compatibility=HostingProtocol.compatibility(in); String digest=HostingProtocol.text(in,64); boolean accepting=in.readBoolean(); long expires=in.readLong(); HostingProtocol.end(in);
        return new SessionDescriptor(key,name,compatibility,new JoinReadiness(true,true,true,true,true,true,true),map,digest,accepting,java.time.Instant.ofEpochMilli(expires));
    }
}
