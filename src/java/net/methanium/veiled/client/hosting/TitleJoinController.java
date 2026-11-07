package net.methanium.veiled.client.hosting;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import net.methanium.veiled.client.VeiledServerConnection;
import net.methanium.veiled.hosting.lan.*;
import net.methanium.veiled.hosting.protocol.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

public final class TitleJoinController implements AutoCloseable {
    public enum State { PUBLIC, INCOMPLETE, INVALID, CHECKING, FRIEND, UNAVAILABLE, JOINING }
    private final TitleScreen screen;
    private final ScheduledExecutorService scheduler=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Code-Lookup").factory());
    private ScheduledFuture<?> debounce;
    private CompletableFuture<?> lookup;
    private long generation;
    private volatile boolean closed;
    private String raw="";
    private State state=State.PUBLIC;
    private SessionDescriptor resolved;
    private final net.methanium.veiled.hosting.transport.OwnedResources discovery=new net.methanium.veiled.hosting.transport.OwnedResources();
    private List<LocalSession> locals=List.of();
    private Runnable render=() -> {};
    public TitleJoinController(TitleScreen screen,String draft) {
        this.screen=screen; input(draft);
        var compatibility=HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
        PrivateHosting.network().supply(() -> discovery.own(new LanDiscovery(compatibility,snapshot -> Minecraft.getInstance().execute(() -> {
            if (current()) { locals=snapshot; render.run(); }
        })))).exceptionally(failure -> {
            if (!closed) net.methanium.veiled.Veiled.LOGGER.debug("LAN discovery is unavailable",failure);
            return null;
        });
    }
    public String raw() { return raw; }
    public State state() { return state; }
    public List<LocalSession> locals() { return locals; }
    public void renderer(Runnable render) { this.render=render; render.run(); }
    public void input(String text) {
        raw=text; long request=++generation; resolved=null;
        if (debounce!=null) debounce.cancel(false); if (lookup!=null) lookup.cancel(false);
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
                lookup=PrivateHosting.lookup(code).whenComplete((result,failure) -> Minecraft.getInstance().execute(() -> {
                    if (!current(request,code)) return;
                    resolved=failure==null?result.orElse(null):null;
                    var compatibility=HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name());
                    state=resolved!=null && resolved.acceptingPlayers() && compatibility.accepts(resolved.compatibility(),JoinRoute.RELAY)
                        && resolved.readiness().readyFor(JoinRoute.RELAY)?State.FRIEND:State.UNAVAILABLE;
                    render.run();
                }));
            }),250,TimeUnit.MILLISECONDS);
        }
        render.run();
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
        if (PrivateHosting.busy() || locals.isEmpty()) return;
        var fresh=locals.stream().filter(value -> System.nanoTime()-value.receivedAt()<6_000_000_000L).toList();
        if (fresh.size()==1 && fresh.getFirst().endpoints().size()==1) {
            var selected=fresh.getFirst(); PrivateHosting.join(screen,null,selected.descriptor(),selected.endpoints().getFirst(),
                () -> current() && System.nanoTime()-selected.receivedAt()<6_000_000_000L);
        } else if (!fresh.isEmpty()) Minecraft.getInstance().gui.setScreen(new LocalSessionsScreen(screen,fresh));
    }
    @Override public void close() {
        if (closed) return; closed=true; generation++; scheduler.shutdownNow(); if (lookup!=null) lookup.cancel(false);
        discovery.close(); render=() -> {};
    }
}
