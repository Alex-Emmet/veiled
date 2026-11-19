package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.methanium.veiled.hosting.protocol.session.SessionDescriptor;

import java.time.Instant;
import java.util.concurrent.*;
import net.methanium.veiled.client.VeiledServerConnection;
import net.methanium.veiled.hosting.protocol.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

public final class TitleJoinController implements AutoCloseable {
    public enum State { PUBLIC, INCOMPLETE, INVALID, CHECKING, FRIEND, LOOKUP_FAILED, NOT_FOUND, INCOMPATIBLE, NOT_READY, NOT_ACCEPTING, JOINING }
    private final TitleScreen screen;
    private final ScheduledExecutorService scheduler=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Code-Lookup").factory());
    private ScheduledFuture<?> debounce;
    private net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<java.util.Optional<SessionDescriptor>> lookup;
    private long generation;
    private volatile boolean closed;
    private String raw="";
    private State state=State.PUBLIC;
    private SessionDescriptor resolved;
    private final LocalSessionDiscovery discovery;
    private Runnable render=() -> {};
    public TitleJoinController(TitleScreen screen,String draft,LocalSessionDiscovery discovery) {
        this.screen=screen; this.discovery=discovery; input(draft);
    }
    public String raw() { return raw; }
    public State state() { return state; }
    public java.util.Optional<SessionDescriptor> resolvedRoom() { return java.util.Optional.ofNullable(resolved); }
    public void retryLookup() {
        if (state == State.LOOKUP_FAILED || state == State.NOT_FOUND || state == State.NOT_READY || state == State.NOT_ACCEPTING) input(raw);
    }
    public void renderer(Runnable render) { this.render=render; render.run(); }
    public void input(String text) {
        raw=text; long request=++generation; resolved=null;
        if (debounce!=null) debounce.cancel(false); cancelLookup();
        String canonical;
        try { canonical=JoinCode.normalizeInput(text); }
        catch (IllegalArgumentException invalid) { state=State.INVALID; render.run(); return; }
        if (text.isEmpty()) state=State.PUBLIC;
        else if (canonical.length()!=JoinCode.LENGTH) state=State.INCOMPLETE;
        else {
            state=State.CHECKING;
            var code=JoinCode.parse(canonical);
            debounce=scheduler.schedule(() -> Minecraft.getInstance().execute(() -> {
                if (!current(request,code)) return;
                var handle=PrivateHosting.lookup(code);
                lookup=handle;
                handle.completion().whenComplete((result,failure) -> Minecraft.getInstance().execute(() -> {
                    if (!current(request,code) || lookup!=handle) return;
                    lookup=null;
                    resolved=failure==null?result.orElse(null):null;
                    var compatibility=HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
                    if (failure != null) state=State.LOOKUP_FAILED;
                    else if (resolved == null) state=State.NOT_FOUND;
                    else if (!compatibility.accepts(resolved.compatibility(),JoinRoute.RELAY)) state=State.INCOMPATIBLE;
                    else if (!resolved.readiness().readyFor(JoinRoute.RELAY)) state=State.NOT_READY;
                    else if (!resolved.acceptingPlayers()) state=State.NOT_ACCEPTING;
                    else state=State.FRIEND;
                    render.run();
                }));
            }),250,TimeUnit.MILLISECONDS);
        }
        render.run();
    }
    private void cancelLookup() {
        var previous=lookup; lookup=null;
        if (previous!=null) previous.cancel();
    }
    private boolean current() { return !closed && Minecraft.getInstance().gui.screen()==screen; }
    private boolean current(long request,JoinCode code) {
        if (!current() || request!=generation) return false;
        try { return code.equals(JoinCode.parse(raw)); } catch (IllegalArgumentException invalid) { return false; }
    }
    public void tick() {
        if (state==State.FRIEND && resolved!=null && resolved.leaseExpiresAt().isBefore(Instant.now())) input(raw);
        render.run();
    }
    public void join() {
        if (PrivateHosting.busy() || !Minecraft.getInstance().allowsMultiplayer()) return;
        if (state==State.PUBLIC) {
            var client=Minecraft.getInstance();
            if (client.hasControlDown() && client.hasShiftDown()) client.gui.setScreen(new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(screen));
            else VeiledServerConnection.join(screen);
            return;
        }
        if (state!=State.FRIEND || resolved==null) return;
        var code=JoinCode.parse(raw); var expected=resolved; long request=generation;
        state=State.JOINING; render.run();
        PrivateHosting.join(screen,code,expected,null,() -> current(request,code) && expected==resolved);
    }
    public void local() {
        if (PrivateHosting.busy()) return;
        Minecraft.getInstance().gui.setScreen(new LocalSessionsScreen(screen,discovery));
    }
    @Override public void close() {
        if (closed) return; closed=true; generation++; scheduler.shutdownNow(); cancelLookup();
        render=() -> {};
    }
}
