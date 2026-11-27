package net.methanium.veiled.hosting.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.io.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.HostingConfiguration;
import net.methanium.veiled.hosting.protocol.*;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;

public final class RelayReservation implements AutoCloseable {
    private final RelayControl control;
    private final SessionKey session;
    private final JoinCode code;
    private final int peerCapacity;
    private final AtomicBoolean closed=new AtomicBoolean();
    private volatile Consumer<RelayFrame> events=frame -> {};
    private volatile Runnable stopped=() -> {};
    public RelayReservation(HostingConfiguration config,String name,String map,String digest) throws IOException,InterruptedException {
        this(config,name,map,digest,new net.methanium.veiled.hosting.transport.OwnedResources());
    }
    public RelayReservation(HostingConfiguration config,String name,String map,String digest,
            net.methanium.veiled.hosting.transport.OwnedResources resources) throws IOException,InterruptedException {
        if (!config.relayConfigured()) throw new IOException("Relay service is not configured");
        control=new RelayControl(config.relayHost(),config.relayControlPort(),config.relayTls(),resources,frame -> events.accept(frame),this::close);
        try {
            control.send(HOST,out -> HostingProtocol.text(out,HostingProtocol.RELAY,128));
            var response=control.request(RESERVE,CREATED,out -> {
                HostingProtocol.compatibility(out,HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()));
                HostingProtocol.text(out,name,128); HostingProtocol.text(out,map,128); HostingProtocol.text(out,digest,64);
            });
            var in = response.input();
            session = HostingProtocol.session(in);
            code = JoinCode.parse(HostingProtocol.text(in, 4));
            peerCapacity = in.readUnsignedByte();
            if (peerCapacity < 1 || peerCapacity > HostingProtocol.MAX_RELAY_ROOM_PEERS)
                throw new IOException("Invalid relay room capacity");
            HostingProtocol.end(in);
        } catch (IOException | InterruptedException | RuntimeException failure) { close(); throw failure; }
    }
    public SessionKey session() { return session; }
    public JoinCode code() { return code; }
    public int peerCapacity() { return peerCapacity; }
    public RelayControl control() { return control; }
    public boolean closed() { return closed.get(); }
    public void handlers(Consumer<RelayFrame> events,Runnable stopped) { this.events=events; this.stopped=stopped; if (closed.get()) stopped.run(); }
    @Override public void close() { if (closed.compareAndSet(false,true)) { if (control!=null) control.close(); stopped.run(); } }
}
