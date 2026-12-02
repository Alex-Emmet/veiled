package net.methanium.veiled.infrastructure.acoustic.access;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.spatial.portal.PortalProjectionSnapshot;
import net.methanium.veiled.network.payload.gameplay.spatial.PortalProjectionPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Bounds;
import net.methanium.veiled.spatial.portal.PortalProjectionInstallation;
import net.methanium.veiled.spatial.portal.PortalProjectionKey;
import net.methanium.veiled.spatial.portal.PortalProjectionPage.Kind;
import net.methanium.veiled.spatial.portal.PortalProjectionTree;
import net.minecraft.server.level.ServerPlayer;

public final class PortalProjectionTransport {
    private static final Map<UUID, PortalProjectionTransport> ACTIVE = new HashMap<>();
    private final UUID match;
    private final Map<UUID, Transfer> transfers = new HashMap<>();
    private long generation;
    private boolean staged;
    record Preparation(UUID request, PortalProjectionHeader header, boolean installed) {}
    private final net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor encoder =
        new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor("Veiled-Portal-Projection", 8);
    private final java.util.function.BiPredicate<ServerPlayer, PortalProjectionSnapshot> stillCurrent;
    private final java.util.function.LongSupplier policyRevision;

    private static final class Transfer {
        final ServerPlayer player;
        final net.minecraft.server.network.ServerGamePacketListenerImpl connection;
        final PortalProjectionSnapshot signature;
        final PortalProjectionKey key;
        final UUID request = UUID.randomUUID();
        final Object job = new Object();
        CompletableFuture<PortalProjectionTree> worker;
        final LinkedHashSet<Address> wanted = new LinkedHashSet<>();
        final Map<Address, PortalProjectionInstallation> installations = new HashMap<>();
        final LinkedHashSet<Address> installed = new LinkedHashSet<>();
        PortalProjectionHeader header;
        PortalProjectionTree tree;
        Address sending;
        int kind;
        boolean failed;
        volatile boolean retired;
        int leases;
        long nextHeader;
        PortalProjectionHeader loading;

        AutoCloseable retain() {
            if (retired) throw new IllegalStateException("Portal projection is retired");
            leases++;
            return new AutoCloseable() {
                private boolean held = true;
                @Override public void close() {
                    if (held) {
                        held = false;
                        if (--leases == 0 && retired) tree = null;
                    }
                }
            };
        }

        Transfer(ServerPlayer player, PortalProjectionSnapshot signature, PortalProjectionKey key) {
            this.player = player;
            this.connection = player.connection;
            this.signature = signature;
            this.key = key;
        }
    }

    PortalProjectionTransport(UUID match, java.util.function.BiPredicate<ServerPlayer, PortalProjectionSnapshot> stillCurrent,
            java.util.function.LongSupplier policyRevision) {
        this.match = match;
        this.stillCurrent = stillCurrent;
        this.policyRevision = policyRevision;
    }

    static void request(ServerPlayer player, PortalProjectionPayload.Request request) {
        var owner = ACTIVE.get(request.key().matchId());
        if (owner != null) owner.accept(player, request);
    }

    static void installed(ServerPlayer player, PortalProjectionPayload.Installed receipt) {
        var owner = ACTIVE.get(receipt.header().key().matchId());
        if (owner == null) return;
        var transfer = owner.transfers.get(player.getUUID());
        if (transfer == null || !owner.current(transfer) || transfer.header == null) return;
        var installation = transfer.installations.get(receipt.address());
        if (installation != null && installation.installed(player.connection,
                new PortalProjectionInstallation.Receipt(receipt.request(), receipt.header(), receipt.address()))) {
            transfer.installed.remove(receipt.address());
            transfer.installed.add(receipt.address());
            if (transfer.installed.size() > 128) transfer.installed.remove(transfer.installed.iterator().next());
        }
    }

    boolean synchronize(ServerPlayer player, PortalProjectionSnapshot signature, long policyRevision) {
        if (!ServerPlayNetworking.canSend(player, PortalProjectionPayload.Header.TYPE)
                || !ServerPlayNetworking.canSend(player, PortalProjectionPayload.Page.TYPE)) {
            var obsolete = transfers.remove(player.getUUID());
            if (obsolete != null) cancel(obsolete);
            return false;
        }
        var previousOwner = ACTIVE.putIfAbsent(match, this);
        if (previousOwner != null && previousOwner != this) throw new IllegalStateException("Portal projection owner already exists");
        var contexts = ServerRuntime.get(player.level().getServer()).spatialContexts();
        var current = contexts.current(player);
        var context = current.context().orElse(null);
        if (context == null || !context.dimension().equals(signature.dimension().toString())) {
            var obsolete = transfers.remove(player.getUUID());
            if (obsolete != null) cancel(obsolete);
            return true;
        }
        var transfer = transfers.get(player.getUUID());
        if (transfer == null || transfer.connection != player.connection || !transfer.signature.equals(signature)
                || transfer.key.policyRevision() != policyRevision
                || !transfer.key.contextId().equals(context.id()) || transfer.key.contextSequence() != current.contextSequence()) {
            if (transfer != null) cancel(transfer);
            generation = Math.incrementExact(generation);
            var key = new PortalProjectionKey(match, context.id(), current.contextSequence(), 0, policyRevision, generation);
            transfer = new Transfer(player, signature, key);
            transfers.put(player.getUUID(), transfer);
            var address = Address.containing(player.blockPosition());
            var loading = new PortalProjectionHeader(1, key, signature.dimension(), new Bounds(address, address),
                "0".repeat(64), "0".repeat(64), "0".repeat(64), signature.phase(), true, false);
            transfer.loading = loading;
            ServerPlayNetworking.send(player, new PortalProjectionPayload.Header(transfer.request, loading, PortalProjectionPayload.Status.LOADING));
        }
        if (transfer.failed) return true;
        if (transfer.worker == null) {
            var capture = transfer;
            var admission = encoder.submit(() -> PortalProjectionTree.build(capture.signature, () -> capture.retired));
            if (admission.admitted()) transfer.worker = admission.completion();
        }
        if (transfer.header == null && transfer.worker != null && transfer.worker.isDone() && current(transfer)) {
            try {
                transfer.tree = transfer.worker.join();
                transfer.header = new PortalProjectionHeader(1, transfer.key, signature.dimension(), transfer.tree.coverage(),
                    transfer.tree.root(Kind.GEOMETRY), transfer.tree.root(Kind.POLICY), transfer.tree.root(Kind.OVERLAY),
                    signature.phase(), signature.nightLocked(), signature.administratorBypass());
                ServerPlayNetworking.send(player, new PortalProjectionPayload.Header(transfer.request, transfer.header, status()));
                transfer.nextHeader = player.level().getGameTime() + 20;
            } catch (RuntimeException failure) {
                transfer.failed = true;
                net.methanium.veiled.Veiled.LOGGER.warn("Portal projection encoding failed for {}", player.getUUID(), failure);
            }
        }
        if (transfer.header != null && current(transfer)) {
            if (player.level().getGameTime() >= transfer.nextHeader) {
                ServerPlayNetworking.send(player, new PortalProjectionPayload.Header(transfer.request, transfer.header, status()));
                transfer.nextHeader = player.level().getGameTime() + 20;
            }
            offer(transfer);
        }
        return true;
    }

    private PortalProjectionPayload.Status status() {
        return staged ? PortalProjectionPayload.Status.STAGED : PortalProjectionPayload.Status.ACTIVE;
    }

    void staged(boolean value) {
        if (staged == value) return;
        staged = value;
        transfers.values().forEach(transfer -> transfer.nextHeader = 0);
    }

    Preparation preparation(ServerPlayer player, java.util.Set<Address> required) {
        var transfer = transfers.get(player.getUUID());
        if (transfer == null || transfer.player != player || transfer.header == null || !current(transfer)) return null;
        return new Preparation(transfer.request, transfer.header, required.stream().filter(transfer.header.coverage()::contains)
            .allMatch(transfer.installed::contains));
    }

    void retain(java.util.Set<UUID> present) {
        for (var id : java.util.List.copyOf(transfers.keySet())) {
            if (present.contains(id)) continue;
            cancel(transfers.remove(id));
        }
    }

    private boolean current(Transfer transfer) {
        return !transfer.retired && transfers.get(transfer.player.getUUID()) == transfer && transfer.player.connection == transfer.connection
            && transfer.connection.isAcceptingMessages()
            && transfer.signature.dimension().equals(transfer.player.level().dimension().identifier())
            && transfer.key.policyRevision() == policyRevision.getAsLong()
            && stillCurrent.test(transfer.player, transfer.signature)
            && ServerRuntime.get(transfer.player.level().getServer()).spatialContexts()
                .matches(transfer.player, transfer.key.contextId(), transfer.key.contextSequence());
    }

    private void accept(ServerPlayer player, PortalProjectionPayload.Request request) {
        var transfer = transfers.get(player.getUUID());
        if (transfer == null || transfer.player != player || !current(transfer) || transfer.header == null
                || !transfer.request.equals(request.request()) || !transfer.key.equals(request.key())
                || !transfer.header.dimension().equals(request.dimension())) return;
        for (var address : request.addresses()) {
            if (!transfer.header.coverage().contains(address) || transfer.wanted.size() >= 32
                    || !transfer.installations.containsKey(address) && transfer.installations.size() >= 32) continue;
            transfer.wanted.add(address);
            var previous = transfer.installations.remove(address);
            if (previous != null) previous.close();
            var ownership = transfer.retain();
            transfer.installations.put(address, new PortalProjectionInstallation(player.connection, transfer.request,
                transfer.header, java.util.Set.of(address), () -> {
                    try { ownership.close(); } finally { transfer.installations.remove(address); }
                }));
        }
        offer(transfer);
    }

    private void offer(Transfer transfer) {
        if (transfer.wanted.isEmpty() && transfer.sending == null) return;
        var scheduler = ServerRuntime.get(transfer.player.level().getServer()).assetSendScheduler();
        scheduler.offer(transfer.job, transfer.player, () -> 16 * 1024, sender -> {
            if (!current(transfer)) return false;
            if (transfer.sending == null) {
                var next = transfer.wanted.iterator();
                if (!next.hasNext()) return false;
                transfer.sending = next.next();
                next.remove();
                transfer.kind = 0;
            }
            try {
                var page = transfer.tree.page(transfer.key, transfer.sending, Kind.values()[transfer.kind++]);
                sender.send(new PortalProjectionPayload.Page(transfer.request, transfer.header, page));
            } catch (IOException failure) {
                transfer.failed = true;
                return false;
            }
            if (transfer.kind == Kind.values().length) transfer.sending = null;
            return transfer.sending != null || !transfer.wanted.isEmpty();
        }, transfer::retain);
    }

    private void cancel(Transfer transfer) {
        transfer.retired = true;
        ServerRuntime.get(transfer.player.level().getServer()).assetSendScheduler().cancel(transfer.job);
        if (transfer.worker != null) transfer.worker.cancel(false);
        for (var installation : java.util.List.copyOf(transfer.installations.values())) installation.close();
        transfer.wanted.clear();
        transfer.sending = null;
        if (transfer.leases == 0) transfer.tree = null;
    }

    void release() {
        ACTIVE.remove(match, this);
        for (var transfer : java.util.List.copyOf(transfers.values())) {
            try {
                if (transfer.player.connection == transfer.connection && transfer.connection.isAcceptingMessages())
                    ServerPlayNetworking.send(transfer.player, new PortalProjectionPayload.Header(transfer.request,
                        transfer.header == null ? transfer.loading : transfer.header, PortalProjectionPayload.Status.RETIRED));
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not retire portal projection for {}", transfer.player.getUUID(), failure);
            } finally { cancel(transfer); }
        }
        transfers.clear();
        encoder.drain();
    }

    public static void registerReceivers() {
        ServerPlayNetworking.registerGlobalReceiver(PortalProjectionPayload.Request.TYPE,
            (payload, context) -> request(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(PortalProjectionPayload.Installed.TYPE,
            (payload, context) -> installed(context.player(), payload));
    }
}
