package net.methanium.veiled.server.hosting.lan;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.lan.*;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.server.hosting.HostedAdmissions;
import net.methanium.veiled.server.hosting.HostedServerContext;
import net.methanium.veiled.server.lobby.LobbyAvailability;
import net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints;
import net.minecraft.server.MinecraftServer;

public final class ServerLanListingProjection {
    private final MinecraftServer server;
    private final Supplier<UUID> roomEpoch;
    private final Supplier<LobbyAvailability> publicLobby;
    private final BooleanSupplier hostedDestinationReady;
    private final BooleanSupplier stopping;
    private final BooleanSupplier privateMatch;
    private final HostedServerContext hosted;
    private final AtomicReference<LanListing> published = new AtomicReference<>();
    private long revision;

    public ServerLanListingProjection(MinecraftServer server, HostedServerContext hosted,
            Supplier<UUID> roomEpoch, Supplier<LobbyAvailability> publicLobby, BooleanSupplier hostedDestinationReady,
            BooleanSupplier stopping, BooleanSupplier privateMatch) {
        this.server = server; this.hosted = hosted; this.roomEpoch = roomEpoch;
        this.publicLobby = publicLobby; this.hostedDestinationReady = hostedDestinationReady;
        this.stopping = stopping; this.privateMatch = privateMatch;
    }
    public LanListing snapshot() { return published.get(); }
    public void clear() { published.set(null); }
    public void publish() {
        if (!server.isSameThread()) throw new IllegalStateException("LAN projection requires server thread");
        if (stopping.getAsBoolean() || server.getPort() <= 0 || hosted == null && server.getMotd() == null) {
            clear();
            return;
        }
        var lobby = hosted == null ? publicLobby.get() : null;
        boolean destination = lobby != null ? lobby.normalArrivalAvailable() : hostedDestinationReady.getAsBoolean();
        boolean voice = hosted == null ? net.methanium.veiled.infrastructure.voice.VoiceServerReadiness.ready(server)
            : HostedVoiceEndpoints.get(hosted.session()) != null;
        if (!destination || !voice) { clear(); return; }
        var players = server.getPlayerList().getPlayers().stream().filter(player ->
            ((HostingCommonConnectionAccess) player.connection).veiled$connection().isConnected()).toList();
        int connected = players.size();
        int limit = server.getPlayerList().getMaxPlayers();
        int local = (int) players.stream().filter(player ->
            ((HostingCommonConnectionAccess) player.connection).veiled$connection().isMemoryConnection()).count();
        var load = hosted == null ? null : HostedAdmissions.lanLoad(server);
        int capacity = load == null ? limit : Math.min(limit, load.externalEntryLimit() + local);
        int free = load == null ? Math.max(0, limit - connected) : Math.max(0,
            Math.min(limit - connected, load.externalEntryLimit() - load.occupiedExternalEntries()));
        var advertisement = hosted == null ? null : hosted.advertisement().get();
        if (hosted != null && advertisement == null) { clear(); return; }
        var route = hosted == null ? new LanRoute.Dedicated(roomEpoch.get())
            : new LanRoute.Managed(hosted.session(), advertisement.selection().archiveSha256());
        var owner = hosted == null ? null : server.getPlayerList().getPlayer(hosted.owner());
        String name = hosted == null ? server.getMotd() : owner == null ? "Host" : owner.getGameProfile().name();
        name = listingName(name, "Server");
        var readiness = new JoinReadiness(true, true, true, hosted == null || advertisement != null,
            voice, false, false);
        boolean accepting = destination && (load == null || !load.locked() && hosted.sharingMode() != SharingMode.INTERNET_ONLY);
        var arrival = lobby == null ? (privateMatch.getAsBoolean() ? LanArrivalHint.PRIVATE_MATCH : LanArrivalHint.WAITING_ROOM)
            : switch (lobby.destination()) {
                case FALLBACK -> LanArrivalHint.SERVER_WAITING;
                case PUBLIC_LOBBY -> LanArrivalHint.PUBLIC_LOBBY;
                case RECOVERY, UNAVAILABLE -> throw new IllegalStateException("Destination is not joinable");
            };
        var current = published.get();
        var candidate = new LanListing(route, revision, name, hosted == null ? Optional.empty() : Optional.of(listingName(advertisement.displayName(), "Map")),
            HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()), readiness,
            new LanPopulation(connected, capacity, free), arrival, accepting);
        if (!candidate.equals(current)) {
            candidate = new LanListing(route, ++revision, name, candidate.mapName(), candidate.compatibility(), readiness,
                candidate.population(), arrival, accepting);
            published.set(candidate);
        }
    }
    private static String listingName(String value, String fallback) {
        var result = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < value.length();) {
            int point = value.codePointAt(offset);
            offset += Character.charCount(point);
            if (Character.isISOControl(point)) continue;
            int size = point <= 0x7f ? 1 : point <= 0x7ff ? 2 : point <= 0xffff ? 3 : 4;
            if (bytes + size > LanListing.NAME_BYTES) break;
            result.appendCodePoint(point);
            bytes += size;
        }
        String name = result.toString().trim();
        return name.isEmpty() ? fallback : name;
    }

}
