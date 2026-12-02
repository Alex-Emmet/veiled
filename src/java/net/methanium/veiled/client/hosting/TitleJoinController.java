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
    public enum State { PUBLIC, INCOMPLETE, INVALID, CHECKING, RETIRING, FRIEND, LOOKUP_FAILED, NOT_FOUND, INCOMPATIBLE, NOT_READY, NOT_ACCEPTING, JOINING }
    private final TitleScreen screen;
    private final ScheduledExecutorService scheduler=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Code-Lookup").factory());
    private ScheduledFuture<?> debounce;
    private net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<java.util.Optional<SessionDescriptor>> lookup;
    private long generation;
    private final net.methanium.veiled.client.request.ReadRetryGate availability = new net.methanium.veiled.client.request.ReadRetryGate(net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.retryInterval(), net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.joinLookupDeadline());
    private long attempt;
    private CompletableFuture<?> lookupWorkerFinished = CompletableFuture.completedFuture(null);
    private volatile boolean closed;
    private String raw="";
    private State state=State.PUBLIC;
    private SessionDescriptor resolved;
    private Runnable render=() -> {};
    public TitleJoinController(TitleScreen screen,String draft) {
        this.screen=screen; input(draft);
    }
    public String raw() { return raw; }
    public State state() { return state; }
    public java.util.Optional<SessionDescriptor> resolvedRoom() { return java.util.Optional.ofNullable(resolved); }
    public void renderer(Runnable render) { this.render=render; render.run(); }
    public void input(String text) {
        raw=text; long request=++generation; resolved=null;
        availability.stop();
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
                availability.restart();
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
        if (!current()) return;
        if (!availability.enabled() && (state == State.FRIEND || state == State.INCOMPATIBLE)
                && resolved != null && !resolved.leaseExpiresAt().isAfter(Instant.now())) {
            availability.restart();
            if (state == State.FRIEND) state = State.CHECKING;
        }
        if (availability.expired(attempt)) {
            availability.retry(attempt);
            cancelLookup();
            resolved = null;
            state = State.LOOKUP_FAILED;
        }
        if (availability.due() && !lookupWorkerFinished.isDone()) state = State.RETIRING;
        if (availability.due() && lookupWorkerFinished.isDone() && !PrivateHosting.busy()) {
            JoinCode code;
            try { code = JoinCode.parse(raw); } catch (IllegalArgumentException invalid) { return; }
            long request = generation;
            if (state == State.RETIRING) state = State.CHECKING;
            long started = availability.begin();
            attempt = started;
            net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<java.util.Optional<SessionDescriptor>> handle;
            try { handle = PrivateHosting.lookup(code); }
            catch (RuntimeException failure) {
                availability.retry(started);
                resolved = null; state = State.LOOKUP_FAILED;
                render.run();
                return;
            }
            lookup = handle;
            lookupWorkerFinished = handle.workerFinished();
            handle.completion().whenComplete((result, failure) -> Minecraft.getInstance().execute(() -> {
                if (!current(request, code) || lookup != handle || !availability.owns(started) || state == State.JOINING) return;
                lookup = null;
                resolved = failure == null && result != null ? result.orElse(null) : null;
                var compatibility = HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
                if (failure != null) state = State.LOOKUP_FAILED;
                else if (resolved == null) state = State.NOT_FOUND;
                else if (!compatibility.accepts(resolved.compatibility(), JoinRoute.RELAY)) state = State.INCOMPATIBLE;
                else if (!resolved.readiness().readyFor(JoinRoute.RELAY)) state = State.NOT_READY;
                else if (!resolved.acceptingPlayers()) state = State.NOT_ACCEPTING;
                else state = State.FRIEND;
                if ((state != State.FRIEND && state != State.INCOMPATIBLE)
                        || !resolved.leaseExpiresAt().isAfter(Instant.now())) {
                    Throwable cause = failure;
                    while (cause != null && cause.getCause() != null && !(cause instanceof net.methanium.veiled.hosting.protocol.relay.RelayRejectedException)) cause = cause.getCause();
                    long delay = cause instanceof net.methanium.veiled.hosting.protocol.relay.RelayRejectedException rejected ? rejected.retryAfterMillis() : 0;
                    availability.retry(started, java.time.Duration.ofMillis(delay));
                    if (state == State.FRIEND) state = State.CHECKING;
                }
                else availability.stop();
                render.run();
            }));
        }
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
        if (state!=State.FRIEND || resolved==null || !resolved.leaseExpiresAt().isAfter(Instant.now())) return;
        var code=JoinCode.parse(raw); var expected=resolved; long request=generation;
        availability.stop();
        state=State.JOINING; render.run();
        PrivateHosting.join(screen,code,expected,null,() -> current(request,code) && expected==resolved);
    }
    @Override public void close() {
        if (closed) return; closed=true; generation++; availability.stop(); scheduler.shutdownNow(); cancelLookup();
        render=() -> {};
    }
}
