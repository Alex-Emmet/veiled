package net.methanium.veiled.server;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Server-thread admission for optional legacy asset fragments. */
public final class AssetSendScheduler {
    private static final int MAX_JOBS = 256;
    private static final int MAX_PER_PEER = 8;
    private static final int MAX_PER_TICK = 16;
    private static final int MAX_PEER_PER_TICK = 4;
    private static final int MAX_BYTES_PER_TICK = 512 * 1024;
    private static final int MAX_PEER_BYTES_PER_TICK = 128 * 1024;
    private record Job(ServerPlayer player, Object connection, IntSupplier bytes, BooleanSupplier send) {}
    private final MinecraftServer server;
    private final LinkedHashMap<Object, Job> jobs = new LinkedHashMap<>();

    public AssetSendScheduler(MinecraftServer server) { this.server = server; }

    /** The callback sends at most one fragment and returns whether another may be sent. */
    public boolean offer(Object key, ServerPlayer player, IntSupplier encodedBound, BooleanSupplier send) {
        if (jobs.containsKey(key)) return true;
        if (jobs.size() >= MAX_JOBS || jobs.values().stream().filter(job -> job.player() == player).count() >= MAX_PER_PEER) return false;
        jobs.put(key, new Job(player, player.connection, encodedBound, send));
        return true;
    }

    public void cancel(Object key) { jobs.remove(key); }

    public void tick() {
        var counts = new IdentityHashMap<ServerPlayer, Integer>();
        var bytes = new IdentityHashMap<ServerPlayer, Integer>();
        int sent = 0, spent = 0;
        while (!jobs.isEmpty() && sent < MAX_PER_TICK) {
            boolean progressed = false;
            var visited = Collections.newSetFromMap(new IdentityHashMap<ServerPlayer, Boolean>());
            for (var entry : List.copyOf(jobs.entrySet())) {
                if (sent >= MAX_PER_TICK) break;
                Object key = entry.getKey(); Job job = entry.getValue();
                if (jobs.get(key) != job) continue;
                var player = job.player();
                if (server.getPlayerList().getPlayer(player.getUUID()) != player || player.connection != job.connection()) {
                    jobs.remove(key); progressed = true; continue;
                }
                int bound = job.bytes().getAsInt();
                if (bound <= 0 || bound > MAX_PEER_BYTES_PER_TICK) { jobs.remove(key); progressed = true; continue; }
                if (!visited.add(player) || counts.getOrDefault(player, 0) >= MAX_PEER_PER_TICK
                        || bound > MAX_BYTES_PER_TICK - spent
                        || bound > MAX_PEER_BYTES_PER_TICK - bytes.getOrDefault(player, 0)) continue;
                jobs.remove(key); progressed = true;
                sent++; counts.merge(player, 1, Integer::sum);
                spent += bound; bytes.merge(player, bound, Integer::sum);
                try {
                    boolean more = job.send().getAsBoolean();
                    if (more) jobs.put(key, job);
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.debug("Optional asset delivery failed", failure);
                }
            }
            if (!progressed) break;
        }
    }

    public void close() { jobs.clear(); }
}
