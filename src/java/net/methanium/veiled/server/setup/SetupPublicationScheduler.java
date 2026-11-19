package net.methanium.veiled.server.setup;

import net.methanium.veiled.server.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.setup.settings.GameSettingsPayload;
import net.methanium.veiled.network.payload.setup.snapshot.MatchSetupPayload;
import net.methanium.veiled.network.payload.setup.roster.RosterSetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.setup.room.MatchSetupView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public final class SetupPublicationScheduler {
    public interface Access {
        long tick();
        boolean waiting();
        boolean activeMatch();
        boolean settingsAvailable();
        int waitingPlayerCount();
        List<ServerPlayer> players();
        boolean administrator(ServerPlayer player);
        void send(ServerPlayer player, CustomPacketPayload payload);
        SetupSnapshotPayload snapshot();
        void prepareReferences();
        void sendReferences(ServerPlayer player);
        BookReferenceView bookReference();
    }

    private final Access access;
    private final Map<UUID, Long> referenceRequests = new HashMap<>();
    private RosterSetupView publishedRoleSetup;
    private MatchSetupView publishedMatchSetup;
    private BookReferenceView publishedBookReference;
    private long lastBookPublicationTick = Long.MIN_VALUE;
    private long referenceRetryAfter;
    private long lastRolePublicationTick = Long.MIN_VALUE;
    private long lastMatchPublicationTick = Long.MIN_VALUE;
    private long lastSettingsPublicationTick = Long.MIN_VALUE;
    private long publishedSettingsRevision = -1;
    private long lastSnapshotPublicationTick = Long.MIN_VALUE;
    private long lastPublishedSnapshotRevision = -1;
    private int publishedLobbyPlayerCount = -1;
    private long lastLobbyPresenceTick = Long.MIN_VALUE;
    private boolean roleSetupDirty;
    private boolean waitingProjectionsDirty = true;
    private long lastWaitingProjectionTick = Long.MIN_VALUE;

    public SetupPublicationScheduler(Access access) { this.access = access; }

    public void requestReferences(ServerPlayer player) {
        long tick = access.tick();
        if (tick - referenceRequests.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2) < 20) return;
        referenceRequests.put(player.getUUID(), tick);
        access.sendReferences(player);
    }
    public void disconnected(UUID player) { referenceRequests.remove(player); }

    public void markRoleSetupDirty() { roleSetupDirty = true; }
    public boolean takeRoleSetupDirty() {
        boolean dirty = roleSetupDirty;
        roleSetupDirty = false;
        return dirty;
    }
    public void invalidateSetup() { waitingProjectionsDirty = true; }
    public void markBookReferenceDirty() { publishedBookReference = null; }
    public boolean bookReferencePublicationDue(long tick) {
        return tick >= referenceRetryAfter && (publishedBookReference == null || refreshDue(tick, lastBookPublicationTick));
    }

    public void publishBookReference() {
        long tick = access.tick();
        if (tick < referenceRetryAfter) { waitingProjectionsDirty = true; return; }
        access.prepareReferences();
        boolean allSent = true;
        for (var player : access.players()) {
            try { access.sendReferences(player); }
            catch (RuntimeException failure) {
                allSent = false;
                Veiled.LOGGER.warn("Reference delivery failed for {}", player.getUUID(), failure);
            }
        }
        publishedBookReference = allSent ? access.bookReference() : null;
        if (!allSent) { referenceRetryAfter = tick + 20; waitingProjectionsDirty = true; }
        lastBookPublicationTick = tick;
    }

    public void publishLobbyPresence() {
        int count = access.waitingPlayerCount();
        long tick = access.tick();
        if (count == publishedLobbyPlayerCount && !refreshDue(tick, lastLobbyPresenceTick)) return;
        var payload = new net.methanium.veiled.network.payload.match.LobbyPresencePayload(count);
        if (broadcast(payload, false)) publishedLobbyPlayerCount = count;
        lastLobbyPresenceTick = tick;
    }

    private void publishRoleSetup() {
        var view = access.snapshot().rosterSetup();
        long tick = access.tick();
        if (view == publishedRoleSetup && !refreshDue(tick, lastRolePublicationTick)) return;
        if (broadcast(new RosterSetupPayload(view, false), true)) publishedRoleSetup = view;
        lastRolePublicationTick = tick;
    }

    private void publishGameSettings(long tick) {
        if (!access.settingsAvailable()) return;
        var view = access.snapshot().gameSettings();
        if (view.revision() == publishedSettingsRevision && !refreshDue(tick, lastSettingsPublicationTick)) return;
        if (broadcast(new GameSettingsPayload(view, false), true)) publishedSettingsRevision = view.revision();
        lastSettingsPublicationTick = tick;
    }

    private void publishMatchSetup() {
        if (access.activeMatch()) return;
        var view = access.snapshot().matchSetup();
        long tick = access.tick();
        if (view == publishedMatchSetup && !refreshDue(tick, lastMatchPublicationTick)) return;
        if (broadcast(new MatchSetupPayload(view, false), true)) publishedMatchSetup = view;
        lastMatchPublicationTick = tick;
    }

    private void publishCompleteSetupSnapshot(long tick) {
        var snapshot = access.snapshot();
        if (snapshot.revision() == lastPublishedSnapshotRevision && !refreshDue(tick, lastSnapshotPublicationTick)) return;
        if (broadcast(snapshot, true)) lastPublishedSnapshotRevision = snapshot.revision();
        lastSnapshotPublicationTick = tick;
    }

    public void publishSetupBaseline(ServerPlayer player) {
        if (!access.administrator(player)) return;
        access.send(player, access.snapshot());
    }

    public void publishPendingConfiguration(long tick) {
        if (!access.waiting()) return;
        boolean periodicRefresh = refreshDue(tick, lastWaitingProjectionTick);
        if (!waitingProjectionsDirty && !periodicRefresh) return;
        waitingProjectionsDirty = false;
        lastWaitingProjectionTick = tick;
        publishProjection("lobby-presence", this::publishLobbyPresence);
        publishProjection("role-setup", this::publishRoleSetup);
        publishProjection("game-settings", () -> publishGameSettings(tick));
        publishProjection("match-setup", this::publishMatchSetup);
        publishProjection("complete-setup", () -> publishCompleteSetupSnapshot(tick));
        publishProjection("book-reference", this::publishBookReference);
    }

    private void publishProjection(String name, Runnable publish) {
        try { publish.run(); }
        catch (RuntimeException failure) {
            waitingProjectionsDirty = true;
            Veiled.LOGGER.warn("Waiting configuration publication failed: {}", name, failure);
        }
    }

    private boolean broadcast(CustomPacketPayload payload, boolean administratorsOnly) {
        boolean allSent = true;
        for (var player : access.players()) {
            if (administratorsOnly && !access.administrator(player)) continue;
            try { access.send(player, payload); }
            catch (RuntimeException failure) {
                allSent = false;
                Veiled.LOGGER.warn("Could not send {} to {}", payload.type().id(), player.getUUID(), failure);
            }
        }
        return allSent;
    }

    private static boolean refreshDue(long tick, long previous) {
        return previous == Long.MIN_VALUE || tick - previous >= 100L;
    }
}
