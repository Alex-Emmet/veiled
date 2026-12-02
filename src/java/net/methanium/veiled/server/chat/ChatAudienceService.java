package net.methanium.veiled.server.chat;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.spatial.VoiceRoutingRegistry;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

public final class ChatAudienceService {
    private static final ThreadLocal<Deque<Frame>> broadcasts = new ThreadLocal<>();
    private ChatAudienceService() {}

    private record Admission(ChatAudiencePolicy.Member member, boolean lobbyFallback) {}

    public static final class Frame {
        private final Map<ServerPlayer, Admission> members;
        private final Map<ServerPlayer, ServerLevel> levels;
        private final SpatialVoiceSnapshot spatial;

        private Frame(Map<ServerPlayer, Admission> members, Map<ServerPlayer, ServerLevel> levels,
                SpatialVoiceSnapshot spatial) {
            this.members = Collections.unmodifiableMap(new IdentityHashMap<>(members));
            this.levels = Collections.unmodifiableMap(new IdentityHashMap<>(levels));
            this.spatial = spatial;
        }

        public ChatAudiencePolicy.Member member(ServerPlayer player) {
            var captured = members.get(player);
            return captured == null
                ? new ChatAudiencePolicy.Member(player.getUUID(), null, ChatAudiencePolicy.Kind.OTHER, false)
                : captured.member();
        }

        public boolean localAudienceAllows(ServerPlayer source, ServerPlayer target) {
            var from = members.get(source);
            var to = members.get(target);
            if (from == null || to == null) return false;
            if (from.lobbyFallback() && to.lobbyFallback()) return true;
            return levels.get(source) == levels.get(target) && ChatSpatialAudience.mayHear(spatial, source, target);
        }
    }

    public static void broadcast(MinecraftServer server, Runnable operation) {
        if (!server.isSameThread()) throw new IllegalStateException("Chat audience must be captured on the server thread");
        Frame frame = capture(server);
        var stack = broadcasts.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            broadcasts.set(stack);
        }
        stack.push(frame);
        try {
            operation.run();
        } finally {
            stack.pop();
            if (stack.isEmpty()) broadcasts.remove();
        }
    }

    public static Frame frameForCurrentBroadcast() {
        var stack = broadcasts.get();
        if (stack == null || stack.isEmpty()) throw new IllegalStateException("No captured chat broadcast");
        return stack.peek();
    }

    private static Frame capture(MinecraftServer server) {
        var manager = ServerRuntime.find(server);
        var session = manager == null ? null : manager.session();
        var spatial = VoiceRoutingRegistry.forServer(server).snapshot();
        var members = new IdentityHashMap<ServerPlayer, Admission>();
        var levels = new IdentityHashMap<ServerPlayer, ServerLevel>();
        for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
            levels.put(player, player.level());
            members.put(player, admission(player, manager, session, spatial));
        }
        return new Frame(members, levels, spatial);
    }

    private static Admission admission(ServerPlayer player, GameManager manager, GameSession session,
            SpatialVoiceSnapshot spatial) {
        var id = player.getUUID();
        if (manager == null) return new Admission(
            new ChatAudiencePolicy.Member(id, null, ChatAudiencePolicy.Kind.OTHER, true), true);
        var access = manager.observerInteractions().capture(player);
        var endpoint = spatial.endpoint(player);
        boolean transitioning = endpoint != null && (endpoint.status() == SpatialVoiceSnapshot.Status.TRANSITIONING
            || endpoint.status() == SpatialVoiceSnapshot.Status.PENDING);
        boolean available = access.currentConnection() && !access.evacuationPending() && !transitioning;
        var observer = access.entry();
        if (observer != null) {
            boolean active = available && session != null && observer.matchId().equals(session.matchId())
                && access.currentMatchLevel() && !access.matchTerminating()
                && (!observer.administrative() || access.administrativePermission());
            return new Admission(new ChatAudiencePolicy.Member(id, observer.matchId().value(),
                observer.administrative() ? ChatAudiencePolicy.Kind.ADMIN_OBSERVER : ChatAudiencePolicy.Kind.OBSERVER,
                active), false);
        }
        if (session != null && session.findPlayer(id) != null) return new Admission(new ChatAudiencePolicy.Member(
            id, session.matchId().value(), ChatAudiencePolicy.Kind.PARTICIPANT,
            available && access.currentMatchLevel() && !access.matchTerminating()), false);
        var context = manager.spatialContexts().current(player).context();
        boolean establishedLobby = context.map(view -> view.kind() == SpatialContextKind.PUBLIC_LOBBY)
            .orElse(endpoint == null || endpoint.status() == SpatialVoiceSnapshot.Status.UNMANAGED);
        boolean lobbyFallback = session == null && available && establishedLobby && !manager.privateWaitingRestricted(player);
        boolean localContext = endpoint != null && endpoint.status() == SpatialVoiceSnapshot.Status.ACTIVE
            && context.map(view -> view.kind() != SpatialContextKind.MATCH && view.id().equals(endpoint.contextId())
                && view.dimension().equals(player.level().dimension().identifier().toString())).orElse(false);
        return new Admission(new ChatAudiencePolicy.Member(id, null, ChatAudiencePolicy.Kind.OTHER,
            available && !manager.privateWaitingRestricted(player) && (lobbyFallback || localContext)), lobbyFallback);
    }
}
