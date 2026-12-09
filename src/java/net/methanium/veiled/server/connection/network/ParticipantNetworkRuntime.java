package net.methanium.veiled.server.connection.network;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOutcomePayload;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestHeader;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol.Status;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

public final class ParticipantNetworkRuntime {
    public enum Traffic {
        PRIVATE(8, 4), BROADCAST(3, 1), READ(4, 2), READY(2, 1), MUTATION_WIRE(12, 6), CONTROL(8, 2),
        NAVIGATION(NavigationGraphRequestPayload.ADMISSION_BURST, NavigationGraphRequestPayload.ADMISSION_REFILL);

        final int capacity;
        final int refill;

        Traffic(int capacity, int refill) {
            this.capacity = capacity;
            this.refill = refill;
        }
    }

    private static final int RECOVERY_PER_TICK = 4;
    private static final int FEEDBACK_INTERVAL = 20;
    private static final int RECOVERY_INTERVAL = 10;
    private static final int REFUSAL_CAPACITY = 16, REFUSAL_REFILL = 1;

    private record Window(GameSession session, int round, net.methanium.veiled.game.session.state.MatchPhase phase,
            boolean paused, int roleGeneration, long lifeRevision,
            net.methanium.veiled.game.mechanics.meeting.MeetingState meeting, UUID nominee) {
        static Window capture(GameSession session, UUID participant) {
            if (session == null || session.finished()) return null;
            var player = session.findPlayer(participant);
            if (player == null) return null;
            return new Window(session, session.round(), session.phase(), session.paused(), player.roleGeneration(),
                player.lifeRevision(), session.meeting().state(), session.meeting().currentNominee());
        }
    }

    private static final class Scope {
        final UUID playerId;
        final GameplayReceiptLedger receipts = new GameplayReceiptLedger();
        final InventoryReceiptLedger inventory = new InventoryReceiptLedger();
        final Connection connection;
        final java.util.EnumMap<Traffic, ParticipantIngressBudget> credits = new java.util.EnumMap<>(Traffic.class);
        final ParticipantIngressBudget refusals;
        long feedbackAt;
        long recoveryAt;
        GameSession pendingMatch;
        boolean participantView;
        RequestObserverResynchronizationPayload observerView;
        int consecutiveFailures;
        Window window;
        UUID windowId;
        boolean windowSent;

        Scope(ServerPlayer player, Connection connection, long tick) {
            this.playerId = player.getUUID();
            this.connection = connection;
            for (Traffic traffic : Traffic.values()) {
                credits.put(traffic, new ParticipantIngressBudget(traffic.capacity, traffic.refill, tick));
            }
            refusals = new ParticipantIngressBudget(REFUSAL_CAPACITY, REFUSAL_REFILL, tick);
        }

        boolean spend(Traffic kind, long tick) {
            return credits.get(kind).spend(tick);
        }

        void clearRecovery() {
            pendingMatch = null;
            participantView = false;
            observerView = null;
        }
    }

    private final Map<UUID, Scope> scopes = new HashMap<>();
    private final ArrayDeque<Scope> recovery = new ArrayDeque<>();
    private long tick;

    public void join(ServerPlayer player, Connection connection) {
        Scope current = scopes.get(player.getUUID());
        if (current != null && current.connection == connection) return;
        Scope joined = new Scope(player, connection, tick);
        Scope old = scopes.put(player.getUUID(), joined);
        if (old != null) recovery.remove(old);
        ServerPlayNetworking.send(player, new GameplayRequestProtocol.Scope(joined.receipts.nonce,
            net.methanium.veiled.game.items.item.transaction.ItemRequestIds.nowMillis()));
    }

    public void disconnect(UUID playerId, Connection connection) {
        Scope scope = scopes.get(playerId);
        if (scope != null && scope.connection == connection) {
            scopes.remove(playerId);
            recovery.remove(scope);
        }
    }

    public boolean disconnectStalledPhaseClient(MinecraftServer server, ServerPlayer player, ServerGamePacketListenerImpl expected) {
        if (!server.isSameThread()) throw new IllegalStateException("Participant disconnection requires the server thread");
        if (player.connection != expected || !current(server, player, scopes.get(player.getUUID()))) return false;

        expected.disconnect(Component.translatable("disconnect.veiled.phase_readiness"));
        return true;
    }

    public AdmissionDecision tryAdmit(MinecraftServer server, ServerPlayer player, Traffic traffic) {
        if (!server.isSameThread()) throw new IllegalStateException("Participant admission requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope)) return new AdmissionDecision.ObsoleteConnection();
        var budget = scope.credits.get(traffic);
        if (budget.spend(tick)) return new AdmissionDecision.Admitted();
        return new AdmissionDecision.Deferred(budget.retryAfterTicks(tick));
    }

    public boolean admit(MinecraftServer server, ServerPlayer player, Traffic traffic) {
        var decision = tryAdmit(server, player, traffic);
        if (decision instanceof AdmissionDecision.Admitted) return true;
        if (decision instanceof AdmissionDecision.Deferred && admitFeedback(server, player)) {
            ServerPlayNetworking.send(player, new ActionResultPayload("gameplay", false, "",
                java.util.List.of(), "error.veiled.gameplay.busy", java.util.List.of(), java.util.List.of()));
        }
        return false;
    }

    public boolean admitFeedback(MinecraftServer server, ServerPlayer player) {
        if (!server.isSameThread()) throw new IllegalStateException("Participant feedback requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope) || tick < scope.feedbackAt) return false;
        scope.feedbackAt = tick + FEEDBACK_INTERVAL;
        return true;
    }

    // Correlated refusals let a client retry promptly; their own budget keeps a request flood from becoming a reply flood.
    public boolean admitRefusal(MinecraftServer server, ServerPlayer player) {
        if (!server.isSameThread()) throw new IllegalStateException("Participant refusal requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        return current(server, player, scope) && scope.refusals.spend(tick);
    }

    public <P extends CustomPacketPayload> void submit(MinecraftServer server, ServerPlayer player, GameSession session,
            Traffic traffic, GameplayRequestHeader header, StreamCodec<RegistryFriendlyByteBuf, P> codec, P payload,
            String action, Runnable operation) {
        if (!server.isSameThread()) throw new IllegalStateException("Gameplay admission requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope) || !scope.receipts.nonce.equals(header.nonce()) || !scope.spend(Traffic.MUTATION_WIRE, tick)) return;
        var receipts = scope.receipts;
        String fingerprint = GameplayRequestProtocol.fingerprint(player.registryAccess(), codec, payload);
        var previous = receipts.previous(header.sequence(), fingerprint);
        if (previous != null) {
            ServerPlayNetworking.send(player, previous);
            return;
        }
        if ((session != null && !ServerRuntime.get(server).playerInputsAllowed(session)) || !sameWindow(scope, session, header)) {
            ServerPlayNetworking.send(player, receipts.complete(header.sequence(), fingerprint, Status.STALE));
            return;
        }
        if (!scope.spend(traffic, tick)) {
            ServerPlayNetworking.send(player, receipts.busy(header.sequence(), fingerprint));
            return;
        }
        RuntimeException failure = null;
        Status status = Status.ACCEPTED;
        receipts.beginInvocation(fingerprint);
        try {
            operation.run();
        } catch (ItemCommitFailureException fault) {
            var receipt = receipts.complete(header.sequence(), fingerprint, Status.FAULTED);
            ServerRuntime.get(server).recordItemCommitFault(session, fault);
            ServerPlayNetworking.send(player, receipt);
            net.methanium.veiled.network.VeiledNetworking.sendFailure(player, action, fault);
            return;
        } catch (RuntimeException rejected) {
            failure = rejected;
            status = rejected instanceof net.methanium.veiled.game.session.error.GameRuleException
                ? Status.REJECTED : Status.FAULTED;
        } catch (LinkageError fault) {
            receipts.complete(header.sequence(), fingerprint, Status.FAULTED);
            throw fault;
        }
        var receipt = receipts.complete(header.sequence(), fingerprint, status);
        if (failure != null) recover(server, player, session);
        ServerPlayNetworking.send(player, receipt);
        if (failure != null) net.methanium.veiled.network.VeiledNetworking.sendFailure(player, action, failure);
    }

    public <P extends CustomPacketPayload> void submitInventory(
            net.methanium.veiled.network.receiver.common.ParticipantRequestRoute<P> route, P payload,
            ServerPlayNetworking.Context context, InventoryReplayableHandler<P> handler) {
        MinecraftServer server = context.server();
        ServerPlayer player = context.player();
        if (!server.isSameThread()) throw new IllegalStateException("Inventory admission requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope) || !scope.receipts.nonce.equals(handler.nonce().apply(payload))) return;
        boolean cleanup = route.traffic() == Traffic.CONTROL;
        var family = route.family();
        var key = route.contextKey().apply(payload);
        UUID operation = route.operationId().apply(payload);
        InventoryRequestAdmission.submit(scope.inventory, scope.credits.get(cleanup ? Traffic.CONTROL : Traffic.MUTATION_WIRE),
            cleanup ? null : scope.credits.get(route.traffic()), tick, family, key, operation,
            () -> GameplayRequestProtocol.fingerprint(player.registryAccess(), handler.codec(), payload),
            new InventoryRequestAdmission.Steps(ticks -> deferInventory(server, player, family, key, operation, ticks),
                result -> ServerPlayNetworking.send(player, result),
                (result, replay) -> handler.publish().publish(player, payload, result, replay),
                () -> handler.captureFirstArrival().test(player, payload), () -> {
                    try {
                        return handler.executeFresh().apply(player, payload);
                    } catch (ItemCommitFailureException fault) {
                        var manager = ServerRuntime.get(server);
                        manager.recordItemCommitFault(manager.session(), fault);
                        throw fault;
                    }
                }));
    }

    public void queryInventory(MinecraftServer server, ServerPlayer player, InventoryOutcomePayload query) {
        if (!server.isSameThread()) throw new IllegalStateException("Inventory queries require the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope) || !scope.receipts.nonce.equals(query.nonce())) return;
        InventoryRequestAdmission.query(scope.inventory, scope.credits.get(Traffic.CONTROL), tick, query,
            ticks -> deferInventory(server, player, RequestDeferredPayload.Family.INVENTORY_OUTCOME, query.context(),
                query.operationId(), ticks),
            result -> ServerPlayNetworking.send(player, result));
    }

    private void deferInventory(MinecraftServer server, ServerPlayer player, RequestDeferredPayload.Family family,
            RequestDeferredPayload.Context key, UUID operation, int retryAfterTicks) {
        if (admitFeedback(server, player)) ServerPlayNetworking.send(player, new RequestDeferredPayload(family, key, operation,
            Math.clamp(retryAfterTicks, 1, RequestDeferredPayload.MAX_RETRY_TICKS)));
    }

    public void control(MinecraftServer server, ServerPlayer player, GameplayRequestProtocol.Control request) {
        if (!server.isSameThread()) throw new IllegalStateException("Gameplay control requires the server thread");
        Scope scope = scopes.get(player.getUUID());
        if (!current(server, player, scope) || !scope.receipts.nonce.equals(request.nonce()) || !scope.spend(Traffic.CONTROL, tick)) return;
        var receipts = scope.receipts;
        var reply = receipts.previous(request.sequence(), request.fingerprint());
        if (reply == null) {
            reply = request.abandon()
                ? receipts.complete(request.sequence(), request.fingerprint(), Status.ABANDONED)
                : receipts.reply(request.sequence(), Status.BUSY);
        }
        ServerPlayNetworking.send(player, reply);
    }

    private static boolean sameWindow(Scope scope, GameSession session, GameplayRequestHeader header) {
        if (session == null) return header.matchId() == null;
        var current = Window.capture(session, scope.playerId);
        return current != null && current.equals(scope.window) && session.matchId().value().equals(header.matchId())
            && current.round() == header.round() && current.phase() == header.phase()
            && java.util.Objects.equals(scope.windowId, header.window());
    }

    public void publishWindow(MinecraftServer server, ServerPlayer player, GameSession session) {
        var scope = scopes.get(player.getUUID());
        if (!current(server, player, scope)) return;
        updateWindow(scope, admittedSession(server, session));
        sendWindow(scope, player);
    }

    private void refreshWindows(MinecraftServer server, GameSession session) {
        var active = admittedSession(server, session);
        for (var scope : scopes.values()) {
            updateWindow(scope, active);
            if (scope.window == null || scope.windowSent || tick % 2 != 0) continue;
            var player = server.getPlayerList().getPlayer(scope.playerId);
            if (!current(server, player, scope)) continue;
            try {
                sendWindow(scope, player);
            } catch (RuntimeException failure) {
                if (tick % 20 == 0) Veiled.LOGGER.warn("Could not send gameplay request context", failure);
            }
        }
    }

    private static GameSession admittedSession(MinecraftServer server, GameSession session) {
        return session != null && ServerRuntime.get(server).playerInputsAllowed(session) ? session : null;
    }

    private static void updateWindow(Scope scope, GameSession session) {
        Window current = Window.capture(session, scope.playerId);
        if (java.util.Objects.equals(current, scope.window)) return;
        scope.window = current;
        scope.windowId = current == null ? null : UUID.randomUUID();
        scope.windowSent = false;
    }

    private static void sendWindow(Scope scope, ServerPlayer player) {
        if (scope.window == null || scope.windowSent) return;
        var window = scope.window;
        ServerPlayNetworking.send(player, new GameplayRequestProtocol.Window(scope.receipts.nonce,
            window.session().matchId().value(), scope.windowId, window.round(), window.phase()));
        scope.windowSent = true;
    }

    public void recover(MinecraftServer server, ServerPlayer player, GameSession session) {
        var scope = recoveryScope(server, player, session);
        if (scope != null && session.findPlayer(scope.playerId) != null) {
            queue(scope, session);
            scope.participantView = true;
        }
    }

    public void recoverObserver(MinecraftServer server, ServerPlayer player, GameSession session,
            RequestObserverResynchronizationPayload request) {
        var scope = recoveryScope(server, player, session);
        if (scope != null && session.matchId().value().equals(request.matchId())) {
            queue(scope, session);
            scope.observerView = request;
        }
    }

    private Scope recoveryScope(MinecraftServer server, ServerPlayer player, GameSession session) {
        var scope = scopes.get(player.getUUID());
        return session != null && current(server, player, scope) ? scope : null;
    }

    private void queue(Scope scope, GameSession session) {
        if (scope.pendingMatch != session) {
            if (scope.pendingMatch == null) recovery.addLast(scope);
            scope.pendingMatch = session;
            scope.observerView = null;
            scope.participantView = false;
        }
    }

    public void tick(MinecraftServer server, GameSession session) {
        tick++;
        refreshWindows(server, session);
        int dispatched = 0;
        for (int remaining = recovery.size(); remaining > 0 && dispatched < RECOVERY_PER_TICK; remaining--) {
            Scope scope = recovery.removeFirst();
            var player = server.getPlayerList().getPlayer(scope.playerId);
            if (session == null || !current(server, player, scope) || scope.pendingMatch != session || session.finished()) {
                scope.clearRecovery();
                continue;
            }
            if (tick < scope.recoveryAt) {
                recovery.addLast(scope);
                continue;
            }
            dispatched++;
            attempt(scope, player, session);
        }
    }

    private void attempt(Scope scope, ServerPlayer player, GameSession session) {
        boolean participant = scope.participantView;
        var observer = scope.observerView;
        scope.clearRecovery();
        if (!(session.host() instanceof MinecraftMatchHost host)) return;
        try {
            if (participant && session.findPlayer(scope.playerId) != null) {
                host.viewPublisher().resynchronize(scope.playerId);
            }
            if (observer != null) host.viewPublisher().observerViews().resynchronize(player, observer);
            scope.consecutiveFailures = 0;
            scope.recoveryAt = tick + RECOVERY_INTERVAL;
        } catch (RuntimeException | LinkageError failure) {
            if (scope.pendingMatch == null || scope.pendingMatch == session) {
                queue(scope, session);
                scope.participantView |= participant;
                if (scope.observerView == null) scope.observerView = observer;
            }
            scope.consecutiveFailures = Math.min(scope.consecutiveFailures + 1, 6);
            scope.recoveryAt = tick + Math.min(200, RECOVERY_INTERVAL << scope.consecutiveFailures);
            if (scope.consecutiveFailures == 1) Veiled.LOGGER.error("Could not recover a match view", failure);
        }
    }

    public void clear() {
        scopes.clear();
        recovery.clear();
    }

    private boolean current(MinecraftServer server, ServerPlayer player, Scope scope) {
        return player != null && !player.isRemoved() && scope != null && scope.connection.isConnected()
            && scopes.get(scope.playerId) == scope && server.getPlayerList().getPlayer(scope.playerId) == player
            && ((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) player.connection).veiled$connection() == scope.connection;
    }
}
