package net.methanium.veiled.server.spatial;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class SpatialTransfers<T extends SpatialTransfers.Recipient> {
    static class Recipient {
        final ServerPlayer player;
        final long sequence;
        int next = -1;
        long retryAfter;
        boolean manifestSent;

        Recipient(ServerPlayer player, long sequence) {
            this.player = player;
            this.sequence = sequence;
        }
    }

    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final SpatialContextView context;
    private final BiFunction<ServerPlayer, Long, T> factory;
    private final Map<UUID, T> recipients = new LinkedHashMap<>();

    SpatialTransfers(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context,
            BiFunction<ServerPlayer, Long, T> factory) {
        this.server = server;
        this.contexts = contexts;
        this.context = context;
        this.factory = factory;
    }

    void update(Collection<ServerPlayer> candidates, boolean hasAsset, Consumer<T> update) {
        var online = new HashSet<UUID>();
        for (var player : candidates) {
            if (!player.level().dimension().identifier().toString().equals(context.dimension())) continue;
            online.add(player.getUUID());
            long sequence = contexts.attach(player, context).contextSequence();
            if (hasAsset) update.accept(track(player, sequence));
        }
        for (var id : List.copyOf(recipients.keySet())) {
            if (!online.contains(id)) forget(id);
        }
    }

    private T track(ServerPlayer player, long sequence) {
        UUID id = player.getUUID();
        var recipient = recipients.get(id);
        if (recipient == null || recipient.player != player || recipient.sequence != sequence) {
            forget(id);
            recipient = factory.apply(player, sequence);
            recipients.put(id, recipient);
        }
        return recipient;
    }

    boolean canPublish(T recipient) {
        var player = recipient.player;
        return recipients.get(player.getUUID()) == recipient && contexts.canPublishDependents(player, context.id(), recipient.sequence);
    }

    void request(ServerPlayer player, UUID id, long sequence, int fragments) {
        var recipient = recipients.get(player.getUUID());
        int tick = server.getTickCount();
        if (recipient == null || !recipient.manifestSent || recipient.player != player || !context.id().value().equals(id)
                || recipient.sequence != sequence || !canPublish(recipient)
                || tick < recipient.retryAfter || recipient.next >= 0 && recipient.next < fragments) return;
        recipient.next = 0;
        recipient.retryAfter = tick + 100L;
    }

    Collection<T> active() { return recipients.values(); }

    void forget(UUID id) {
        var recipient = recipients.remove(id);
        if (recipient != null) ServerRuntime.get(server).assetSendScheduler().cancel(recipient);
    }

    void forget(ServerPlayer player) {
        var id = player.getUUID();
        var recipient = recipients.get(id);
        if (recipient != null && recipient.player == player) forget(id);
    }
}
