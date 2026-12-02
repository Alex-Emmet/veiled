package net.methanium.veiled.server.runtime;

import io.netty.channel.Channel;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.mixin.network.AssetConnectionAccess;
import net.methanium.veiled.network.asset.AssetReceipt;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

public final class AssetSendScheduler {
    private static final int MAX_JOBS = 256;
    private static final int MAX_PER_PEER = 8;
    private static final int MAX_PER_TICK = 16;
    public static final int MAX_PEER_PER_TICK = 4;
    private static final long MAX_BYTES_PER_TICK = 512 * 1024;
    private static final long MAX_PEER_BYTES_PER_TICK = 128 * 1024;
    private static final long MAX_TRANSPORT_BYTES = 4L * 1024 * 1024;
    private static final long MAX_PEER_TRANSPORT_BYTES = 256L * 1024;
    private static final long RECEIPT_BYTES = 512;

    @FunctionalInterface
    public interface Delivery {
        boolean send(FragmentSender sender);
    }

    @FunctionalInterface
    public interface FragmentSender {
        void send(CustomPacketPayload payload);
    }

    private record Job(ServerPlayer player, ServerGamePacketListenerImpl connection, LongSupplier bytes,
            Delivery delivery, AutoCloseable ownership) {}

    private final MinecraftServer server;
    private final LinkedHashMap<Object, Job> jobs = new LinkedHashMap<>();
    private final AssetTransportCredits<Channel> transport = new AssetTransportCredits<>(MAX_TRANSPORT_BYTES, MAX_PEER_TRANSPORT_BYTES);

    public AssetSendScheduler(MinecraftServer server) { this.server = server; }

    public boolean offer(Object key, ServerPlayer player, LongSupplier encodedBound, Delivery delivery) {
        return offer(key, player, encodedBound, delivery, () -> () -> {});
    }

    public boolean offer(Object key, ServerPlayer player, LongSupplier encodedBound, Delivery delivery,
            Supplier<? extends AutoCloseable> retain) {
        if (jobs.containsKey(key)) return true;
        if (jobs.size() >= MAX_JOBS || jobs.values().stream().filter(job -> job.player() == player).count() >= MAX_PER_PEER) return false;
        jobs.put(key, new Job(player, player.connection, encodedBound, delivery, retain.get()));
        return true;
    }

    public void cancel(Object key) {
        var job = jobs.remove(key);
        if (job != null) release(job);
    }

    private static void release(Job job) {
        try { job.ownership().close(); }
        catch (Exception failure) { Veiled.LOGGER.warn("Asset ownership release failed", failure); }
    }

    private static Channel channel(ServerGamePacketListenerImpl listener) {
        if (listener == null) return null;
        var connection = ((HostingCommonConnectionAccess) listener).veiled$connection();
        return ((AssetConnectionAccess) connection).veiled$assetChannel();
    }

    public void acknowledge(ServerPlayer player, UUID receipt) {
        transport.acknowledge(channel(player.connection), receipt);
    }

    public void tick() {
        transport.retireClosed(channel -> !channel.closeFuture().isDone());
        var counts = new IdentityHashMap<ServerPlayer, Integer>();
        var bytes = new IdentityHashMap<ServerPlayer, Long>();
        int sent = 0;
        long spent = 0;
        while (!jobs.isEmpty() && sent < MAX_PER_TICK) {
            boolean progressed = false;
            var visited = Collections.newSetFromMap(new IdentityHashMap<ServerPlayer, Boolean>());
            for (var entry : List.copyOf(jobs.entrySet())) {
                if (sent >= MAX_PER_TICK) break;
                Object key = entry.getKey();
                Job job = entry.getValue();
                if (jobs.get(key) != job) continue;
                var player = job.player();
                if (server.getPlayerList().getPlayer(player.getUUID()) != player || player.connection != job.connection()) {
                    cancel(key);
                    progressed = true;
                    continue;
                }
                long bound = job.bytes().getAsLong();
                if (bound <= 0 || bound > MAX_PEER_BYTES_PER_TICK - RECEIPT_BYTES) {
                    cancel(key);
                    progressed = true;
                    continue;
                }
                long transportBound = Math.addExact(bound, RECEIPT_BYTES);
                if (!visited.add(player) || counts.getOrDefault(player, 0) >= MAX_PEER_PER_TICK
                        || transportBound > MAX_BYTES_PER_TICK - spent
                        || transportBound > MAX_PEER_BYTES_PER_TICK - bytes.getOrDefault(player, 0L)) continue;
                var channel = channel(job.connection());
                if (channel == null || !channel.isOpen()) {
                    cancel(key);
                    progressed = true;
                    continue;
                }

                var receipt = transport.reserve(channel, transportBound);
                if (receipt == null) continue;

                jobs.remove(key);
                progressed = true;
                sent++;
                counts.merge(player, 1, Integer::sum);
                spent = Math.addExact(spent, transportBound);
                bytes.merge(player, transportBound, Math::addExact);
                var sender = new TransportSend(channel, receipt);
                try {
                    boolean more = job.delivery().send(sender);
                    if (more) jobs.put(key, job);
                    else release(job);
                } catch (RuntimeException failure) {
                    release(job);
                    Veiled.LOGGER.debug("Optional asset delivery failed", failure);
                } finally {
                    sender.active = false;
                    if (!sender.submitted) transport.written(receipt, false);
                }
            }
            if (!progressed) break;
        }
    }

    private final class TransportSend implements FragmentSender {
        private final Channel channel;
        private final UUID receipt;
        private boolean active = true;
        private boolean submitted;

        TransportSend(Channel channel, UUID receipt) {
            this.channel = channel;
            this.receipt = receipt;
        }

        @Override public void send(CustomPacketPayload payload) {
            if (!active || submitted) throw new IllegalStateException("Asset fragment is outside its delivery scope");
            var packet = ServerPlayNetworking.createClientboundPacket(payload);
            var marker = ServerPlayNetworking.createClientboundPacket(new AssetReceipt.Marker(receipt));
            // Write directly so a disconnected connection cannot move the packet into its pre-connect queue.
            var write = channel.write(packet);
            submitted = true;
            // LocalChannel completes the write as soon as it adds the packet to the peer's inbound queue.
            try {
                channel.writeAndFlush(marker).addListener(ignored ->
                    write.addListener(result -> transport.written(receipt, result.isSuccess())));
            } catch (RuntimeException failure) {
                write.addListener(result -> transport.written(receipt, result.isSuccess()));
                throw failure;
            }
        }
    }

    public void close() {
        jobs.values().forEach(AssetSendScheduler::release);
        jobs.clear();
    }
}
