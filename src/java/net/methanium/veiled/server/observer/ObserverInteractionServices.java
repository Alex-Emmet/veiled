package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.runtime.VeiledPermissions;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class ObserverInteractionServices implements ObserverAccessSource {
    private final MinecraftServer server;
    private final Supplier<UUID> roomEpoch;
    private final Supplier<GameSession> session;
    private final MatchAudienceService observers;
    private final Predicate<Level> currentMatchLevel;
    private final Predicate<UUID> evacuationPending;
    private final Predicate<GameSession> matchTerminating;
    private final ObserverPortalFeedback portalFeedback = new ObserverPortalFeedback(this);

    public ObserverInteractionServices(MinecraftServer server, Supplier<UUID> roomEpoch, Supplier<GameSession> session,
            MatchAudienceService observers, Predicate<Level> currentMatchLevel, Predicate<UUID> evacuationPending,
            Predicate<GameSession> matchTerminating) {
        this.server = server;
        this.roomEpoch = roomEpoch;
        this.session = session;
        this.observers = observers;
        this.currentMatchLevel = currentMatchLevel;
        this.evacuationPending = evacuationPending;
        this.matchTerminating = matchTerminating;
    }

    @Override public ObserverAccessFrame capture(ServerPlayer player) {
        if (!server.isSameThread()) throw new IllegalStateException("Observer access must be captured on the server thread");
        UUID id = player.getUUID();
        var active = session.get();
        var entry = observers.find(id).orElse(null);
        return new ObserverAccessFrame(roomEpoch.get(), active, entry,
            server.getPlayerList().getPlayer(id) == player && player.connection != null
                && ((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) player.connection).veiled$connection().isConnected(),
            currentMatchLevel.test(player.level()),
            evacuationPending.test(id), active != null && matchTerminating.test(active),
            VeiledPermissions.canAdminister(player.createCommandSourceStack()));
    }

    public ObserverPortalFeedback portalFeedback() { return portalFeedback; }
}
