package net.methanium.veiled.server.hosting.lan;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.hosting.lan.VanillaLanAdvertiser;
import net.methanium.veiled.hosting.lan.VanillaLanAnnouncementCodec;
import net.minecraft.server.MinecraftServer;

/** Dedicated-server LAN advertisement ownership and retry. */
public final class DedicatedLanAdvertising {
    private static final Map<MinecraftServer, DedicatedLanAdvertising> OWNERS = new IdentityHashMap<>();
    private final MinecraftServer server;
    private final String bindAddress;
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(
        Thread.ofPlatform().daemon().name("Veiled-Dedicated-LAN").factory());
    private record Publishers(VanillaLanAdvertiser vanilla, net.methanium.veiled.hosting.lan.RichLanPublisher rich) implements AutoCloseable {
        @Override public void close() { vanilla.close(); rich.close(); }
    }
    private CompletableFuture<Publishers> pending;
    private Publishers publishers;
    private VanillaLanAdvertiser advertiser;
    private long retryAt;
    private boolean disabled;

    private DedicatedLanAdvertising(MinecraftServer server) {
        this.server = server;
        this.bindAddress = server.getLocalIp();
    }
    public static synchronized void start(MinecraftServer server) {
        if (!server.isDedicatedServer() || OWNERS.containsKey(server)) return;
        var owner = new DedicatedLanAdvertising(server);
        OWNERS.put(server, owner);
        owner.tick();
    }
    public static synchronized void tick(MinecraftServer server) {
        var owner = OWNERS.get(server);
        if (owner != null) owner.tick();
    }
    private void tick() {
        if (pending != null && pending.isDone()) {
            try { publishers = pending.join(); advertiser = publishers == null ? null : publishers.vanilla(); disabled = publishers == null; }
            catch (RuntimeException failure) {
                retryAt = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                net.methanium.veiled.server.ServerRuntime.recordFailure(server,
                    net.methanium.veiled.debug.performance.PerformanceStage.SERVER_MATCH_STARTUP, failure, null);
                net.methanium.veiled.Veiled.LOGGER.warn("Dedicated LAN advertising will retry", failure);
            }
            pending = null;
        }
        var manager = net.methanium.veiled.server.ServerRuntime.find(server);
        var listing = manager == null ? null : manager.lanListing();
        if (!disabled && advertiser == null && pending == null && listing != null && System.nanoTime() >= retryAt) {
            int port = server.getPort();
            pending = CompletableFuture.supplyAsync(() -> {
                try { return open(bindAddress, listing, port); }
                catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            }, worker);
        }
        if (publishers != null) publishers.rich().snapshot(listing);
        if (advertiser != null) advertiser.update(VanillaLanAnnouncementCodec.Kind.DEDICATED_SERVER,
            server.getMotd(), server.getPort(), server.getPort() > 0);
    }
    private static Publishers open(String bind, net.methanium.veiled.hosting.protocol.lan.LanListing listing, int port) throws IOException {
        var settings = new Properties();
        var path = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("veiled-lan.properties");
        if (Files.exists(path)) try (var input = Files.newInputStream(path)) { settings.load(input); }
        String enabled = settings.getProperty("enabled", "true");
        if (!enabled.equals("true") && !enabled.equals("false")) throw new IOException("Invalid LAN enabled value");
        if (!Boolean.parseBoolean(enabled)) return null;
        String configured = settings.getProperty("interface", "").trim();
        if (bind != null && !bind.isBlank() && !bind.equals("0.0.0.0")) {
            InetAddress address = InetAddress.getByName(bind);
            if (!(address instanceof java.net.Inet4Address) || address.isLoopbackAddress() || address.isAnyLocalAddress())
                throw new IOException("LAN advertising requires a non-loopback IPv4 listener");
            NetworkInterface network = NetworkInterface.getByInetAddress(address);
            if (network == null || !configured.isEmpty() && !configured.equals(network.getName()))
                throw new IOException("LAN interface does not match the game listener");
            configured = network.getName();
        }
        var vanilla = new VanillaLanAdvertiser(configured);
        try { return new Publishers(vanilla, new net.methanium.veiled.hosting.lan.RichLanPublisher(listing, port, configured)); }
        catch (IOException | RuntimeException failure) { vanilla.close(); throw failure; }
    }
    public static synchronized void stop(MinecraftServer server) {
        var owner = OWNERS.remove(server);
        if (owner == null) return;
        if (owner.publishers != null) owner.publishers.close();
        if (owner.pending != null) owner.pending.whenComplete((opened, failure) -> {
            if (opened != null) opened.close();
        });
        owner.worker.shutdown();
    }
}
