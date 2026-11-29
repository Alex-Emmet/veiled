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
import net.methanium.veiled.hosting.protocol.session.AttemptId;
import net.methanium.veiled.hosting.protocol.session.Compatibility;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.voice.VoiceGrant;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.SocketPipe;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;

public final class RelayTransportServer implements ManagedService {
    private static final int MAX_RATE_WINDOWS = 8192;
    private static final int RATE_EXPIRATIONS_PER_PASS = 64;
    private static final long RATE_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final SecureRandom random = new SecureRandom();
    private final TicketBook tickets;
    private final RoomDirectory rooms;
    private final RelayVoiceRouter voice;
    private final ServerSocket controlListener, dataListener;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Relay-Leases").factory());
    private final Set<OwnedSocket> sockets = ConcurrentHashMap.newKeySet();
    private final ConnectionAdmission admission;
    private final CompletableFuture<Void> termination=new CompletableFuture<>();
    private final Set<Control> controls=ConcurrentHashMap.newKeySet();
    private final ScheduledFuture<?> expiry;
    private final Map<SessionKey,Control> owners = new HashMap<>();
    private final Map<PeerId,Peer> peers = new HashMap<>();
    private final LinkedHashMap<String, RateWindow> limits = new LinkedHashMap<>();
    private final int maximumPeers;
    private final RelayTransportPolicy policy;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final net.methanium.veiled.hosting.transport.TransportMetrics transportMetrics =
        new net.methanium.veiled.hosting.transport.TransportMetrics();
    private static final JoinReadiness READY = new JoinReadiness(true,true,true,true,true,true,true);

    @FunctionalInterface
    interface DatagramFactory {
        RelayDatagramTransport open(InetSocketAddress address) throws IOException;
    }

    public RelayTransportServer(RelayConfiguration config) throws Exception {
        this(config, config.controlPort(), config.dataPort(), config.voicePort(), JdkRelayDatagramTransport::new);
    }

    RelayTransportServer(RelayConfiguration config, int controlPort, int dataPort, int voicePort,
            DatagramFactory datagrams) throws Exception {
        policy=config.transportPolicy();
        maximumPeers=config.maxPeers(); admission=new ConnectionAdmission(config.maxRooms(),maximumPeers,64,8,Duration.ofSeconds(policy.attachSeconds()).toNanos());
        tickets=new TicketBook(random,System::nanoTime,Duration.ofSeconds(policy.attachSeconds()),maximumPeers*2);
        rooms=new RoomDirectory(random,System::nanoTime,Duration.ofSeconds(policy.leaseSeconds()),config.maxRooms(),128,tickets);
        ServerSocket controls=null, data=null; RelayVoiceRouter udp=null;
        try {
            var factory=config.tls()?javax.net.ssl.SSLServerSocketFactory.getDefault():javax.net.ServerSocketFactory.getDefault();
            controls=factory.createServerSocket(controlPort,64,InetAddress.getByName(config.bindAddress()));
            data=factory.createServerSocket(dataPort,64,InetAddress.getByName(config.bindAddress()));
            udp = new RelayVoiceRouter(config, datagrams.open(new InetSocketAddress(config.bindAddress(), voicePort)));
        } catch (Exception failure) {
            if (controls != null) controls.close(); if (data != null) data.close(); if (udp != null) udp.close();
            workers.shutdownNow(); timer.shutdownNow(); throw failure;
        }
        controlListener=controls; dataListener=data; voice=udp;
        voice.termination().whenComplete((unused,cause) -> { if (!closed.get()) fail(cause==null?new IOException("Voice receiver stopped"):cause); });
        workers.execute(() -> accept(controlListener,false)); workers.execute(() -> accept(dataListener,true));
        expiry=timer.scheduleAtFixedRate(() -> { try { expire(); } catch (RuntimeException failure) { fail(failure); } },1,1,TimeUnit.SECONDS);
    }

    InetSocketAddress controlAddress() { return (InetSocketAddress) controlListener.getLocalSocketAddress(); }
    InetSocketAddress dataAddress() { return (InetSocketAddress) dataListener.getLocalSocketAddress(); }

    private long telemetryWindowStart = System.nanoTime();

    public java.util.List<net.methanium.veiled.telemetry.TelemetryRecord> telemetryWindows() {
        var stats = voice.statistics();
        var values = new java.util.HashMap<String, Long>();
        values.put("received_bytes_total", stats.receivedBytes());
        values.put("authenticated_bytes_total", stats.authenticatedBytes());
        values.put("forwarded_bytes_total", stats.forwardedBytes());
        values.put("global_limited_total", stats.globalLimited());
        values.put("leg_limited_total", stats.legLimited());
        values.put("oversized_total", stats.oversized());
        values.put("unknown_association_total", stats.unknownAssociation());
        values.put("stale_total", stats.stale());
        values.put("invalid_total", stats.invalid());
        values.put("replay_total", stats.replay());
        values.put("missing_endpoint_total", stats.missingEndpoint());
        values.put("remote_unreachable_total", stats.remoteUnreachable());
        values.put("association_exhausted_total", stats.exhausted());
        var records = new java.util.ArrayList<net.methanium.veiled.telemetry.TelemetryRecord>();
        records.add(net.methanium.veiled.telemetry.TelemetryObservation.info("relay.voice.totals", java.util.Map.of(),
            new net.methanium.veiled.telemetry.TelemetryNumbers(values, java.util.Map.of())));
        long now = System.nanoTime(), duration = now - telemetryWindowStart;
        telemetryWindowStart = now;
        var window = transportMetrics.drain();
        window.pipes().forEach((direction, pipe) -> records.add(net.methanium.veiled.telemetry.TelemetryObservation.info("hosting.transport.pipe",
            java.util.Map.of("transport_component", "RELAY_PIPE", "direction", direction.name()),
            new net.methanium.veiled.telemetry.TelemetryNumbers(java.util.Map.of("writes", pipe.writes(), "write_sum_nanos", pipe.writeSumNanos(),
                "written_bytes", pipe.writtenBytes(), "write_failures", pipe.writeFailures(), "blocked_max_nanos", pipe.blockedMaxNanos(),
                "window_duration_nanos", duration), java.util.Map.of()))));
        window.closes().forEach((reason, count) -> {
            if (count != 0) records.add(net.methanium.veiled.telemetry.TelemetryObservation.info("hosting.transport.close",
                java.util.Map.of("transport_component", "RELAY_PIPE", "reason", reason.name()),
                new net.methanium.veiled.telemetry.TelemetryNumbers(java.util.Map.of("count", count, "window_duration_nanos", duration), java.util.Map.of())));
        });
        return records;
    }

    private final class OwnedSocket implements AutoCloseable {
        final Socket socket;
        final ConnectionAdmission.Permit permit;
        final AtomicBoolean ended=new AtomicBoolean();
        final AtomicBoolean cleanupQueued=new AtomicBoolean();
        OwnedSocket(Socket socket,ConnectionAdmission.Permit permit) { this.socket=socket; this.permit=permit; sockets.add(this); }
        void queueClose() {
            if (!cleanupQueued.compareAndSet(false,true)) return;
            try { workers.execute(this::close); }
            catch (RejectedExecutionException failure) { if (!closed.get()) fail(failure); }
        }
        @Override public void close() {
            if (!ended.compareAndSet(false,true)) return;
            try { socket.close(); } catch (IOException ignored) {}
            finally { sockets.remove(this); permit.close(); }
        }
    }
    private final class Control implements AutoCloseable {
        final OwnedSocket transport;
        final ArrayBlockingQueue<RelayFrame> outgoing=new ArrayBlockingQueue<>(32);
        final AtomicBoolean ended=new AtomicBoolean();
        final TokenBucket frames=new TokenBucket(128,128,Duration.ofMinutes(1),System.nanoTime());
        final TokenBucket bytes=new TokenBucket(1024*1024,1024*1024,Duration.ofMinutes(1),System.nanoTime());
        final TokenBucket heartbeats=new TokenBucket(4,24,Duration.ofMinutes(1),System.nanoTime());
        SessionKey session;
        Peer peer;
        final Set<Peer> roomPeers = new HashSet<>();
        JoinCode code;
        boolean accepting=true;
        boolean ready;
        final Map<UUID,Mutation> mutations=new LinkedHashMap<>();
        final ControlLedgerEpoch ledger = new ControlLedgerEpoch();
        Control(OwnedSocket socket) {
            transport=socket; controls.add(this);
            workers.execute(() -> {
                try {
                    while (!ended.get()) {
                        RelayFrame next=outgoing.poll(1,TimeUnit.SECONDS);
                        if (next != null) HostingProtocol.writeFrame(transport.socket.getOutputStream(),next.kind(),next.body());
                    }
                } catch (IOException | InterruptedException failure) { /* The control association owns its room and peers. */ }
                finally { close(); }
            });
        }
        void send(int kind, IOWriter body) throws IOException {
            if (ended.get() || !outgoing.offer(new RelayFrame(kind,HostingProtocol.encode(body)))) {
                close(); throw new IOException("Control response limit");
            }
        }
        @Override public void close() {
            if (!ended.compareAndSet(false,true)) return;
            transport.close(); outgoing.clear(); controls.remove(this);
            List<Peer> owned;
            synchronized (RelayTransportServer.this) {
                if (session != null) { owners.remove(session,this); rooms.controlLost(this); }
                owned=peer == null ? List.copyOf(roomPeers) : List.of(peer);
            }
            owned.forEach(RelayTransportServer.this::closePeer);
        }
    }
    private record Mutation(int operation, byte[] body, RelayControlProtocol.Response response) {
        Mutation { body=body.clone(); }
    }
    private static final class RateWindow {
        final long started;
        long requests;

        RateWindow(long started) { this.started = started; }
    }
    private static final class Rejected extends IOException {
        final String code;
        final long retryAfterMillis;
        Rejected(String code,long retryAfterMillis) { super(code); this.code=code; this.retryAfterMillis=retryAfterMillis; }
    }
    private final class Peer {
        final PeerId id=new PeerId(UUID.randomUUID());
        final SessionKey session;
        final AttemptId attempt;
        final Control guest,owner;
        final long created=System.nanoTime();
        final VoiceGrant guestVoice,hostVoice;
        final AtomicBoolean open=new AtomicBoolean(true);
        SecretToken guestTicket;
        OwnedSocket guestLeg,hostLeg;
        SocketPipe pipe;
        volatile boolean playing;
        ConnectionAdmission.Reservation reservation;
        Peer(SessionKey session, AttemptId attempt, Control guest, Control owner) {
            this.session=session; this.attempt=attempt; this.guest=guest; this.owner=owner;
            guestVoice=VoiceGrant.generate(session,id,random); hostVoice=VoiceGrant.generate(session,id,random);
        }
    }
    private void accept(ServerSocket listener, boolean data) {
        while (!closed.get()) {
            try {
                Socket socket=listener.accept();
                var permit=admission.acquire(socket.getInetAddress(),data,System.nanoTime());
                if (permit==null) { socket.close(); continue; }
                var owned=new OwnedSocket(socket,permit);
                try { workers.execute(() -> {
                    boolean handedOff=false;
                    try {
                        socket.setTcpNoDelay(true);
                        socket.setSoTimeout(policy.attachSeconds()*1000);
                        if(socket instanceof javax.net.ssl.SSLSocket tls) {
                            var deadline=timer.schedule(owned::queueClose,policy.attachSeconds(),TimeUnit.SECONDS);
                            try{tls.startHandshake();}finally{deadline.cancel(false);}
                        }
                        if (data) handedOff=attach(owned);
                        else control(owned);
                    } catch (IOException | RuntimeException failure) { /* Invalid connections never receive another room's authority. */ }
                    finally { if (!handedOff) owned.close(); }
                }); } catch (RejectedExecutionException failure) { owned.close(); if (!closed.get()) fail(failure); }
            } catch (IOException failure) { if (!closed.get()) fail(failure); return; }
        }
    }
    private void control(OwnedSocket socket) throws IOException {
        try (var control=new Control(socket)) {
            RelayFrame first=HostingProtocol.readFrame(socket.socket.getInputStream());
            charge(control,first);
            boolean owner=first.kind()==HOST;
            if (!owner && first.kind()!=GUEST) throw new IOException("Expected a control role");
            var hello=first.input();
            if (!HostingProtocol.RELAY.equals(HostingProtocol.text(hello,128))) throw new IOException("Unsupported relay contract");
            HostingProtocol.end(hello);
            socket.socket.setSoTimeout(policy.leaseSeconds()*1000);
            while (!closed.get() && !control.ended.get()) {
                RelayFrame frame=HostingProtocol.readFrame(socket.socket.getInputStream());
                charge(control,frame);
                if (frame.kind()==HEARTBEAT) {
                    if (!control.heartbeats.take(1,System.nanoTime())) throw new Rejected("rate_limited",1000);
                    HostingProtocol.end(frame.input());
                    synchronized (this) {
                        if (owner && control.session!=null && !rooms.heartbeat(control,control.session,control.ready?READY:new JoinReadiness(false,false,false,false,false,false,false),control.accepting)) throw new IOException("Expired lease");
                    }
                    control.send(HEARTBEAT,out -> {});
                } else if (owner && frame.kind()==PEER_STATE) ownerMessage(control,frame);
                else exchange(control,owner,RelayControlProtocol.decodeRequest(frame));
            }
        }
    }
    private void charge(Control control,RelayFrame frame) throws IOException {
        long now=System.nanoTime();
        if (!control.frames.take(1,now) || !control.bytes.take(Math.max(1,frame.body().length),now)) throw new Rejected("rate_limited",1000);
        if (control.session==null && control.peer==null) rate(control,"pending_frames",256);
    }
    private void exchange(Control control,boolean owner,RelayControlProtocol.Request request) throws IOException {
        int operation = request.operation();
        if (operation == REFRESH_CONTROL) {
            HostingProtocol.end(request.frame().input());
            sendResponse(control, control.ledger.refresh(request, control.mutations::clear));
            return;
        }
        if (owner ? operation!=RESERVE && operation!=CREATE && operation!=REGENERATE && operation!=LOCK && operation!=UPDATE_ROOM_MAP
                : operation!=LOOKUP && operation!=JOIN) throw new IOException("Unauthorized control operation");
        if (request.ledgerEpoch() != control.ledger.current()) {
            sendResponse(control, rejection(request, "stale_ledger_epoch", 0));
            return;
        }
        boolean mutation=operation!=LOOKUP;
        var previous=control.mutations.get(request.operationId());
        RelayControlProtocol.Response response;
        if (previous!=null) {
            response=previous.operation()==operation && Arrays.equals(previous.body(),request.body())
                ? previous.response().forRequest(request) : rejection(request,"operation_reused",0);
        } else if (mutation && control.mutations.size()>=policy.controlMutationOutcomes()) {
            // Never evict a mutation and then execute an old retry as a new side effect.
            response=rejection(request,"refresh_required",0);
        } else {
            try {
                RelayFrame result=owner ? operation==RESERVE ? reserve(control,request.frame()) : ownerMessage(control,request.frame())
                    : guestMessage(control,request.frame());
                response=new RelayControlProtocol.Response(request.requestId(),request.operationId(),operation,result.kind(),request.ledgerEpoch(),result.body(),null,0);
            } catch (Rejected rejected) { response=rejection(request,rejected.code,rejected.retryAfterMillis); }
            catch (RoomDirectory.Unavailable unavailable) { response=rejection(request,"unavailable",0); }
            if (mutation) control.mutations.put(request.operationId(),new Mutation(operation,request.body(),response));
        }
        sendResponse(control, response);
    }

    private static void sendResponse(Control control, RelayControlProtocol.Response response) throws IOException {
        var frame=RelayControlProtocol.encodeResponse(response);
        control.send(frame.kind(),out -> out.write(frame.body()));
    }
    static RelayControlProtocol.Response rejection(RelayControlProtocol.Request request,String code,long retry) {
        return new RelayControlProtocol.Response(request.requestId(),request.operationId(),request.operation(),REJECT,request.ledgerEpoch(),new byte[0],code,retry);
    }
    private RelayFrame reserve(Control control, RelayFrame frame) throws IOException {
        var in=frame.input(); Compatibility compatibility=HostingProtocol.compatibility(in);
        String name=HostingProtocol.text(in,128), map=HostingProtocol.text(in,128), digest=HostingProtocol.text(in,64); HostingProtocol.end(in);
        synchronized (this) {
            if (control.session!=null) throw new IOException("Owner already has a reservation");
            rate(control,"create",policy.createsPerMinute());
            if (!control.transport.permit.promoteHost(System.nanoTime())) throw new Rejected("unavailable",0);
            try {
                var reservation=rooms.reserve(control,new SessionKey(new HostedSessionId(UUID.randomUUID()),0),compatibility,name,map,digest);
                control.session=reservation.key(); control.code=reservation.code(); owners.put(control.session,control);
            } catch (RuntimeException failure) { rooms.controlLost(control); control.close(); throw failure; }
        }
        return new RelayFrame(CREATED, HostingProtocol.encode(out -> {
            HostingProtocol.session(out, control.session);
            HostingProtocol.text(out, control.code.value(), 4);
            out.writeByte(Math.min(maximumPeers, policy.maxRoomPeers()));
        }));
    }
    private RelayFrame ownerMessage(Control control, RelayFrame frame) throws IOException {
        var in=frame.input(); SessionKey key=HostingProtocol.session(in);
        if (!key.equals(control.session)) throw new IOException("Owner session mismatch");
        switch (frame.kind()) {
            case CREATE -> {
                HostingProtocol.end(in);
                synchronized (this) { if (!rooms.heartbeat(control,key,READY,control.accepting)) throw new IOException("Expired reservation"); control.ready=true; }
                return new RelayFrame(CREATED,HostingProtocol.encode(out -> { HostingProtocol.session(out,key); HostingProtocol.text(out,control.code.value(),4); }));
            }
            case PEER_STATE -> {
                PeerId id=new PeerId(HostingProtocol.uuid(in)); int stage=in.readUnsignedByte(); HostingProtocol.end(in);
                Peer peer;
                synchronized (this) {
                    peer=peers.get(id);
                    if (peer==null || peer.owner!=control || !peer.session.equals(key) || !rooms.live(key)) return null;
                    if (stage==PeerStage.PLAYING.ordinal()) peer.playing=true;
                    else if (stage!=PeerStage.CLOSED.ordinal()) throw new IOException("Invalid entitlement transition");
                }
                if (stage==PeerStage.CLOSED.ordinal()) closePeer(peer);
                return null;
            }
            case REGENERATE -> {
                HostingProtocol.end(in);
                synchronized (this) { rate(control,"regenerate",policy.regenerationsPerMinute()); control.code=rooms.regenerate(control,key); }
                return new RelayFrame(CODE,HostingProtocol.encode(out -> HostingProtocol.text(out,control.code.value(),4)));
            }
            case LOCK -> {
                boolean accepting=in.readBoolean(); HostingProtocol.end(in);
                synchronized (this) { control.accepting=accepting; if (!rooms.heartbeat(control,key,control.ready?READY:new JoinReadiness(false,false,false,false,false,false,false),accepting)) throw new IOException("Expired lease"); }
                return new RelayFrame(LOCKED,HostingProtocol.encode(out -> out.writeBoolean(accepting)));
            }
            case UPDATE_ROOM_MAP -> {
                long revision=in.readLong();String map=HostingProtocol.text(in,128),digest=HostingProtocol.text(in,64);HostingProtocol.end(in);
                long committed=rooms.updateMap(control,key,revision,map,digest);
                return new RelayFrame(ROOM_MAP_UPDATED,HostingProtocol.encode(out -> out.writeLong(committed)));
            }
            default -> throw new IOException("Invalid owner operation");
        }
    }
    private RelayFrame guestMessage(Control control, RelayFrame frame) throws IOException {
        var in=frame.input();
        if (frame.kind()==LOOKUP) {
            JoinCode code=JoinCode.parse(HostingProtocol.text(in,32)); HostingProtocol.end(in);
            Optional<SessionDescriptor> descriptor;
            synchronized (this) { rate(control,"lookup",policy.lookupsPerMinute()); rate(control,"lookup/"+code.value(),policy.codeLookupsPerMinute()); descriptor=rooms.lookup(code); }
            return new RelayFrame(FOUND,HostingProtocol.encode(out -> {
                out.writeBoolean(descriptor.isPresent());
                if (descriptor.isPresent()) {
                    var value=descriptor.get(); HostingProtocol.session(out,value.key()); HostingProtocol.text(out,value.hostDisplayName(),128);
                    HostingProtocol.text(out,value.mapDisplayName(),128); HostingProtocol.compatibility(out,value.compatibility());
                    HostingProtocol.text(out,value.archiveSha256(),64);
                    out.writeBoolean(value.acceptingPlayers()); out.writeLong(value.leaseExpiresAt().toEpochMilli());
                }
            }));
        } else if (frame.kind()==JOIN) {
            JoinCode code=JoinCode.parse(HostingProtocol.text(in,32)); SessionKey expected=HostingProtocol.session(in);
            var attempt=new AttemptId(HostingProtocol.uuid(in)); var compatibility=HostingProtocol.compatibility(in); HostingProtocol.end(in);
            Peer peer;
            SecretToken responseTicket;
            synchronized (this) {
                if (control.peer != null) {
                    peer=control.peer;
                    if (!peer.attempt.equals(attempt) || !peer.session.equals(expected) || peer.guestTicket==null || !peer.open.get()) throw new IOException("Attempt is already attached");
                } else {
                    rate(control,"join",policy.joinsPerMinute());
                    Control owner=owners.get(expected);
                    if (owner==null || owner.ended.get() || !rooms.accepts(code,expected,compatibility) || peers.size()>=maximumPeers
                            || owner.roomPeers.size()>=policy.maxRoomPeers()) throw new Rejected("unavailable",0);
                    peer=new Peer(expected,attempt,control,owner);
                    peer.reservation=control.transport.permit.promoteGuest(peer.id,System.nanoTime());
                    if (peer.reservation==null) throw new Rejected("unavailable",0);
                    try {
                        peer.guestTicket=tickets.issue(new TicketBook.Binding(expected,0,peer.id,TicketPurpose.GUEST_GAME_ATTACH));
                        peers.put(peer.id,peer); control.peer=peer;
                        owner.roomPeers.add(peer);
                        voice.add(peer.guestVoice,peer.hostVoice,() -> peer.open.get() && !peer.guest.ended.get() && !peer.owner.ended.get() && rooms.live(peer.session),() -> peer.playing, () -> queueVoiceRetirement(peer));
                    } catch (RuntimeException failure) { closePeer(peer); throw failure; }
                }
                responseTicket=peer.guestTicket;
            }
            Peer granted=peer;
            return new RelayFrame(GRANTED,HostingProtocol.encode(out -> {
                HostingProtocol.session(out,granted.session); HostingProtocol.uuid(out,granted.id.value());
                HostingProtocol.text(out,responseTicket.wireValue(),43); granted.guestVoice.write(out);
            }));
        } else throw new IOException("Invalid guest operation");
    }
    private boolean attach(OwnedSocket socket) throws IOException {
        RelayFrame frame=HostingProtocol.readFrame(socket.socket.getInputStream());
        if (frame.kind()!=ATTACH) throw new IOException("Expected data attach");
        var in=frame.input(); int purpose=in.readUnsignedByte();
        if (purpose>=TicketPurpose.values().length) throw new IOException("Unknown ticket purpose");
        SecretToken token=new SecretToken(HostingProtocol.text(in,43)); HostingProtocol.end(in);
        TicketPurpose expected=TicketPurpose.values()[purpose];
        Peer peer; SecretToken hostTicket=null; boolean paired;
        synchronized (this) {
            var binding=tickets.consume(token,expected).orElseThrow(() -> new IOException("Invalid attach ticket"));
            peer=peers.get(binding.peerId());
            if (peer==null || !peer.open.get() || !peer.session.equals(binding.session()) || !rooms.live(peer.session)
                    || binding.controllerEpoch()!=0 || peer.owner.ended.get()) throw new IOException("Expired data attachment");
            if (!socket.permit.attach(peer.reservation,expected,System.nanoTime())) { closePeer(peer); throw new IOException("Data reservation expired or consumed"); }
            if (expected==TicketPurpose.GUEST_GAME_ATTACH) {
                if (peer.guestLeg!=null) throw new IOException("Duplicate guest leg");
                peer.guestLeg=socket; peer.guestTicket=null;
                try { hostTicket=tickets.issue(new TicketBook.Binding(peer.session,0,peer.id,TicketPurpose.HOST_GAME_ATTACH)); }
                catch (RuntimeException failure) { closePeer(peer); throw failure; }
            } else {
                if (peer.hostLeg!=null || peer.guestLeg==null) throw new IOException("Duplicate or premature host leg");
                peer.hostLeg=socket;
            }
            paired=peer.guestLeg!=null && peer.hostLeg!=null;
        }
        try { if (hostTicket!=null) {
            SecretToken issued=hostTicket;
            peer.owner.send(OPEN_HOST,out -> {
                HostingProtocol.session(out,peer.session); HostingProtocol.uuid(out,peer.id.value());
                HostingProtocol.text(out,issued.wireValue(),43); peer.hostVoice.write(out);
            });
        }
        if (paired) workers.execute(() -> activate(peer));
        } catch (IOException | RuntimeException failure) { closePeer(peer); throw failure; }
        return true;
    }
    private void activate(Peer peer) {
        try {
            if (!peer.open.get() || !rooms.live(peer.session) || peer.owner.ended.get()) throw new IOException("Revoked pair");
            var guest=peer.guestLeg.socket; var host=peer.hostLeg.socket;
            if (guest.getInputStream().available()!=0 || host.getInputStream().available()!=0) throw new IOException("Premature raw bytes");
            SocketPipe pipe=new SocketPipe(guest,host,() -> closePeer(peer),timer,workers,transportMetrics);
            synchronized (this) {
                if (!peer.open.get() || !rooms.live(peer.session) || peer.pipe!=null) { pipe.close(); return; }
                peer.pipe=pipe;
            }
            HostingProtocol.writeFrame(guest.getOutputStream(),STREAM_READY,new byte[0]);
            if (!peer.open.get()) throw new IOException("Revoked pair");
            HostingProtocol.writeFrame(host.getOutputStream(),STREAM_READY,new byte[0]);
            if (!peer.open.get()) throw new IOException("Revoked pair");
            pipe.start();
        } catch (IOException | RuntimeException failure) { closePeer(peer); }
    }
    private void queueVoiceRetirement(Peer peer) {
        try {
            timer.execute(() -> closePeer(peer));
        } catch (RejectedExecutionException failure) {
            if (!closed.get()) throw failure;
        }
    }

    private void closePeer(Peer peer) {
        if (!peer.open.compareAndSet(true,false)) return;
        synchronized (this) {
            peers.remove(peer.id, peer);
            peer.owner.roomPeers.remove(peer);
            tickets.revokePeer(peer.session, peer.id);
            voice.remove(peer.guestVoice, peer.hostVoice);
        }
        if (peer.pipe!=null) peer.pipe.close();
        if (peer.guestLeg!=null) peer.guestLeg.close(); if (peer.hostLeg!=null) peer.hostLeg.close();
        try { peer.guest.close(); } finally { if (peer.reservation!=null) peer.reservation.close(); }
    }
    private synchronized void rate(Control control, String operation, int maximum) throws IOException {
        long now = System.nanoTime();
        String key = control.transport.socket.getInetAddress().getHostAddress() + "/" + operation;
        RateWindow window = limits.get(key);
        if (window != null && now - window.started >= RATE_WINDOW_NANOS) {
            limits.remove(key);
            window = null;
        }
        if (window == null) {
            if (limits.size() >= MAX_RATE_WINDOWS) expireRateWindows(now);
            if (limits.size() >= MAX_RATE_WINDOWS) throw new Rejected("rate_limited", 60_000);
            window = new RateWindow(now);
            limits.put(key, window);
        }
        if (++window.requests > maximum)
            throw new Rejected("rate_limited", Math.max(1, 60_000 - TimeUnit.NANOSECONDS.toMillis(now - window.started)));
    }

    private void expireRateWindows(long now) {
        for (int removed = 0; removed < RATE_EXPIRATIONS_PER_PASS; removed++) {
            var oldest = limits.firstEntry();
            if (oldest == null || now - oldest.getValue().started < RATE_WINDOW_NANOS) return;
            limits.pollFirstEntry();
        }
    }

    private void expire() {
        List<Peer> snapshot; List<Control> abandoned;
        long now=System.nanoTime();
        synchronized (this) {
            rooms.expire();
            tickets.expire();
            expireRateWindows(now);
            snapshot = List.copyOf(peers.values());
            abandoned = owners.entrySet().stream().filter(item -> !rooms.live(item.getKey())).map(Map.Entry::getValue).toList();
        }
        for (OwnedSocket socket : sockets) if (socket.permit.expire(now)) socket.queueClose();
        for (Peer peer : snapshot) if (!rooms.live(peer.session) || !peer.playing && now-peer.created>Duration.ofSeconds(peer.pipe==null?policy.attachSeconds():policy.admissionSeconds()).toNanos()) closePeer(peer);
        abandoned.forEach(Control::close);
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        try { controlListener.close(); } catch (IOException ignored) {}
        try { dataListener.close(); } catch (IOException ignored) {}
        List<Peer> snapshot; synchronized (this) { snapshot=List.copyOf(peers.values()); }
        snapshot.forEach(this::closePeer); sockets.forEach(OwnedSocket::close);
        voice.close(); timer.shutdownNow(); workers.shutdownNow();
        termination.complete(null);
    }
    @Override public void awaitLocalStop() throws InterruptedException {
        ManagedService.awaitTermination(timer);
        ManagedService.awaitTermination(workers);
        voice.awaitLocalStop();
    }

    private void fail(Throwable failure) { termination.completeExceptionally(failure); }
    @Override public CompletionStage<Void> termination() { return termination; }
    @Override public boolean ready() { return !closed.get() && !termination.isDone() && !controlListener.isClosed() && !dataListener.isClosed() && voice.ready() && !expiry.isDone(); }
    public long[] admissionCounts() { return admission.counts(); }
}
