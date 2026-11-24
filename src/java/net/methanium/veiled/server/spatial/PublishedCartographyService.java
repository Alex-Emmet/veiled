package net.methanium.veiled.server.spatial;

import static net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.PAGE_SIZE;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.*;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;
import net.methanium.veiled.network.view.cartography.CartographyDocumentKey;
import net.minecraft.server.level.ServerPlayer;

public final class PublishedCartographyService {
    private record Source(MapDefinition local, MapRelease release) {}
    private record Index(List<CartographyCatalogueEntry> entries, Map<CartographyDocumentKey, Source> sources) {}
    private static final class PageDelivery {
        final ServerPlayer player;
        final UUID epoch;
        final long revision;
        int next;
        long retryAfter;
        boolean sent;
        boolean complete;

        PageDelivery(ServerPlayer player, UUID epoch, long revision) {
            this.player = player;
            this.epoch = epoch;
            this.revision = revision;
        }
    }
    private static final class Transfer {
        final ServerPlayer player;
        final Request request;
        CompletableFuture<byte[]> future;
        byte[] bytes;
        int next = -1;
        long retryAfter;
        Transfer(ServerPlayer player, Request request) { this.player = player; this.request = request; }
    }
    public record Inputs(net.minecraft.server.MinecraftServer server, boolean hosted,
            java.util.function.Supplier<java.util.Collection<MapDefinition>> maps,
            java.util.function.LongSupplier configRevision, java.util.function.Supplier<String> waitingMap,
            java.util.function.Predicate<ServerPlayer> canEdit,
            java.util.function.Supplier<net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection> selection,
            java.util.function.Supplier<net.methanium.veiled.map.packageio.InstalledPackageRegistry.Lease> source,
            java.util.function.Supplier<UUID> roomEpoch,
            net.methanium.veiled.server.presentation.MatchPacketSender packets,
            net.methanium.veiled.server.runtime.AssetSendScheduler assets) {}
    private final Inputs inputs;
    private final net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor io = new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor("Veiled-Published-Maps", 8);
    private final Map<UUID, Transfer> transfers = new LinkedHashMap<>();
    private final Map<UUID, Long> requestedAt = new HashMap<>();
    private final Map<UUID, PageDelivery> deliveries = new HashMap<>();
    private Map<UUID, Boolean> access = Map.of();
    private List<MapDefinition> indexedMaps = List.of();
    private UUID indexEpoch;
    private Index index = new Index(List.of(), Map.of());
    private boolean indexing, closed;
    private long revision, nextRefresh;
    private long configRevision = -1;
    private java.net.URI origin;

    public PublishedCartographyService(Inputs inputs) { this.inputs = inputs; }
    public void tick() {
        if (closed) return;
        long tick = inputs.server().getTickCount();
        UUID epoch = inputs.roomEpoch().get();
        var maps = List.copyOf(inputs.maps().get());
        if (!indexing && (!epoch.equals(indexEpoch) || !maps.equals(indexedMaps) || tick >= nextRefresh)) rebuild(maps, epoch);
        long config = inputs.configRevision().getAsLong();
        if (configRevision != config) { configRevision = config; revision++; deliveries.clear(); }
        var nextAccess = new HashMap<UUID, Boolean>();
        for (var player : inputs.server().getPlayerList().getPlayers()) nextAccess.put(player.getUUID(), inputs.canEdit().test(player));
        if (!nextAccess.equals(access)) { access = Map.copyOf(nextAccess); revision++; deliveries.clear(); }
        var online = new HashSet<UUID>();
        for (var player : inputs.server().getPlayerList().getPlayers()) {
            UUID id = player.getUUID(); online.add(id);
            var delivery = deliveries.get(id);
            if (delivery == null || delivery.player != player || delivery.revision != revision || !delivery.epoch.equals(epoch)) {
                delivery = new PageDelivery(player, epoch, revision);
                deliveries.put(id, delivery);
            }
            if (!delivery.complete && tick >= delivery.retryAfter) schedulePage(delivery);
        }
        deliveries.keySet().retainAll(online); requestedAt.keySet().retainAll(online);
        for (var id : List.copyOf(transfers.keySet())) if (!online.contains(id)) cancel(id, null);
        for (var transfer : List.copyOf(transfers.values())) {
            if (!epoch.equals(transfer.request.epoch()) || !index.sources().containsKey(transfer.request.key())) {
                cancel(transfer.player.getUUID(), transfer.request.requestId());
                continue;
            }
            if (transfer.bytes == null || tick < transfer.retryAfter) continue;
            inputs.assets().offer(transfer, transfer.player,
                () -> transfer.next < 0 ? 4096 : Math.min(CartographyLimits.FRAGMENT_BYTES,
                    transfer.bytes.length - transfer.next * CartographyLimits.FRAGMENT_BYTES) + 4096, () -> {
                if (transfers.get(transfer.player.getUUID()) != transfer || !inputs.roomEpoch().get().equals(transfer.request.epoch())
                        || !index.sources().containsKey(transfer.request.key())) return false;
                send(transfer, inputs.server().getTickCount());
                return transfers.get(transfer.player.getUUID()) == transfer && inputs.server().getTickCount() >= transfer.retryAfter;
            });
        }
    }

    private void schedulePage(PageDelivery delivery) {
        int page = delivery.next;
        inputs.assets().offer(delivery, delivery.player, () -> PAGE_SIZE * 6144 + 4096, () -> {
            UUID id = delivery.player.getUUID();
            if (closed || deliveries.get(id) != delivery || delivery.complete || delivery.next != page || revision != delivery.revision
                    || !inputs.roomEpoch().get().equals(delivery.epoch)) return false;

            int from = page * PAGE_SIZE;
            int to = from + Math.min(PAGE_SIZE, index.entries().size() - from);
            var source = inputs.hosted() ? inputs.source().get() : null;
            String installedId = source == null ? null : "release:" + source.release().releaseId();
            String selectedMap = inputs.waitingMap().get();
            boolean canEdit = inputs.canEdit().test(delivery.player);
            var rows = index.entries().subList(from, to).stream().map(e -> e.capabilities(
                inputs.hosted() ? e.id().equals(installedId) : e.packageAvailable() && e.mapId().equals(selectedMap),
                canEdit && e.packageAvailable() && e.compatible() && !inputs.hosted())).toList();
            delivery.retryAfter = inputs.server().getTickCount() + 100;
            inputs.packets().send(delivery.player, new Catalogue(delivery.epoch, delivery.revision, page,
                to == index.entries().size(), rows));
            delivery.sent = true;
            return false;
        });
    }

    public void acknowledge(ServerPlayer player, CatalogueAck ack) {
        var delivery = deliveries.get(player.getUUID());
        if (delivery == null || delivery.player != player || !delivery.epoch.equals(ack.epoch())
                || !delivery.epoch.equals(inputs.roomEpoch().get()) || ack.revision() != revision || delivery.revision != revision
                || !delivery.sent || delivery.complete || ack.page() != delivery.next) return;

        delivery.next++;
        delivery.complete = (long) delivery.next * PAGE_SIZE >= index.entries().size();
        delivery.sent = false;
        delivery.retryAfter = 0;
    }

    private void rebuild(List<MapDefinition> maps, UUID epoch) {
        indexing = true;
        indexedMaps = maps;
        indexEpoch = epoch;
        nextRefresh = inputs.hosted() ? inputs.server().getTickCount() + 600 : Long.MAX_VALUE;
        if (inputs.hosted() && origin == null) {
            try { origin = net.methanium.veiled.hosting.HostingConfiguration.load().catalogueBaseUri(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Configured cartography catalogue could not be loaded", failure); }
        }
        var catalogueOrigin = origin;
        var installed = inputs.hosted() ? inputs.selection().get() : null;
        var installedReleaseId = inputs.hosted() && inputs.source().get() != null ? inputs.source().get().release().releaseId() : null;
        io.supply(() -> {
            var entries = new ArrayList<CartographyCatalogueEntry>(); var sources = new HashMap<CartographyDocumentKey, Source>();
            for (var map : maps) {
                CartographyDocumentKey key = null;
                if (map.cartography() != null) {
                    try {
                        String hash = CartographyCodec.hash(CartographyCodec.encode(map.cartography()));
                        key = new CartographyDocumentKey(installed == null ? "published" : "installed", map.id(),
                            installed == null ? map.revision() + ":" + map.artifactRevision() : installed.archiveSha256(), hash);
                        sources.put(key, new Source(map, null));
                    } catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Published map preview is unavailable for {}", map.id(), failure); }
                }
                entries.add(new CartographyCatalogueEntry(installedReleaseId == null ? "local:" + map.id() : "release:" + installedReleaseId, map.id(), map.displayName(), key, true,
                    map.schemaVersion() == MapDefinition.CURRENT_SCHEMA, false, false));
            }
            if (catalogueOrigin != null) try (var catalogue = new PublishedCatalogue(catalogueOrigin)) {
                for (var family : catalogue.families()) for(var version:family.releases()) {
                    var release=version.release();
                    if (installed != null && installed.equals(release.selection())) {
                        entries.replaceAll(e -> e.id().equals("release:"+release.releaseId())
                            ? new CartographyCatalogueEntry(e.id(),e.mapId(),e.displayName(),e.document(),true,e.compatible(),false,false,
                                family.key(),version.versionLabel(),version.publicationSequence(),version.preferred()):e);
                        continue;
                    }
                    var preview = release.preview();
                    var key = preview == null ? null : new CartographyDocumentKey("catalogue", release.selection().mapId(), release.releaseId(), preview.sha256());
                    if (key != null) sources.put(key, new Source(null, release));
                    boolean installedRelease = installed != null && installed.equals(release.selection());
                    boolean compatible = release.compatibility().canLoadOn(net.methanium.veiled.hosting.HostCompatibility.current(release.compatibility().requiredStemIds()));
                    entries.add(new CartographyCatalogueEntry("release:" + release.releaseId(), release.selection().mapId(), release.displayName(), key,
                         installedRelease, compatible, false, false,family.key(),version.versionLabel(),version.publicationSequence(),version.preferred()));
                }
            } catch (Exception failure) { net.methanium.veiled.Veiled.LOGGER.warn("Configured cartography catalogue could not be refreshed", failure); }
            entries.sort(Comparator.comparing(CartographyCatalogueEntry::displayName, String.CASE_INSENSITIVE_ORDER).thenComparing(CartographyCatalogueEntry::id));
            return new Index(List.copyOf(entries), Map.copyOf(sources));
        }).whenComplete((next, failure) -> inputs.server().execute(() -> {
            if (closed) return;
            indexing = false;
            if (!epoch.equals(inputs.roomEpoch().get()) || !maps.equals(List.copyOf(inputs.maps().get()))
                    || inputs.hosted() && !Objects.equals(installed, inputs.selection().get())) {
                nextRefresh = 0;
                return;
            }
            if (failure != null) {
                nextRefresh = inputs.server().getTickCount() + 100;
                net.methanium.veiled.Veiled.LOGGER.warn("Published cartography index failed", failure);
                return;
            }
            if (!next.entries().equals(index.entries())) { index = next; revision++; deliveries.clear(); }
        }));
    }

    public void request(ServerPlayer player, Request request) {
        if (closed || !inputs.roomEpoch().get().equals(request.epoch()) || inputs.server().getPlayerList().getPlayer(player.getUUID()) != player) return;
        var source = index.sources().get(request.key());
        long tick = inputs.server().getTickCount(); UUID id = player.getUUID();
        if (source == null || tick - requestedAt.getOrDefault(id, Long.MIN_VALUE / 2) < 10 || transfers.size() >= 2 && !transfers.containsKey(id)) {
            inputs.packets().send(player, new Failure(inputs.roomEpoch().get(), request.requestId(), "screen.veiled.catalogue.unavailable")); return;
        }
        requestedAt.put(id, tick); cancel(id, null);
        var transfer = new Transfer(player, request); transfers.put(id, transfer);
        transfer.future = io.supply(() -> {
            try {
                byte[] bytes;
                if (source.local() != null) bytes = CartographyCodec.encode(source.local().cartography());
                else try (var catalogue = new PublishedCatalogue(Objects.requireNonNull(origin))) { bytes = catalogue.previewBytes(source.release()); }
                if (!CartographyCodec.hash(bytes).equals(request.key().sha256())) throw new IllegalStateException("Published preview changed");
                return bytes;
            } catch (Exception failure) { throw new java.util.concurrent.CompletionException(failure); }
        });
        transfer.future.whenComplete((bytes, failure) -> inputs.server().execute(() -> {
            if (closed || transfers.get(id) != transfer || inputs.server().getPlayerList().getPlayer(id) != player) return;
            if (failure != null) {
                transfers.remove(id);
                inputs.packets().send(player, new Failure(inputs.roomEpoch().get(), request.requestId(), "screen.veiled.catalogue.unavailable"));
            } else transfer.bytes = bytes;
        }));
    }
    private void send(Transfer t, long tick) {
        if (t.bytes == null || tick < t.retryAfter) return;
        int size = CartographyLimits.FRAGMENT_BYTES;
        try {
            if (t.next < 0) {
                inputs.packets().send(t.player, new Manifest(inputs.roomEpoch().get(), t.request.requestId(), t.request.key(), t.bytes.length,
                    (t.bytes.length + size - 1) / size)); t.next = 0; return;
            }
            int offset = t.next * size;
            inputs.packets().send(t.player, new Fragment(inputs.roomEpoch().get(), t.request.requestId(), t.request.key(), t.next,
                Arrays.copyOfRange(t.bytes, offset, Math.min(t.bytes.length, offset + size))));
            t.next++;
            if (t.next * size >= t.bytes.length) transfers.remove(t.player.getUUID(), t);
        } catch (RuntimeException failure) { t.retryAfter = tick + 20; }
    }
    public void cancel(ServerPlayer player, Cancel request) {
        if (inputs.roomEpoch().get().equals(request.epoch())) cancel(player.getUUID(), request.requestId());
    }

    void cancel(UUID player, UUID request) {
        var transfer = transfers.get(player);
        if (transfer == null || request != null && !request.equals(transfer.request.requestId())) return;
        transfers.remove(player);
        inputs.assets().cancel(transfer);
        if (transfer.future != null) transfer.future.cancel(true);
    }
    public void close() { closed = true; for (UUID id : List.copyOf(transfers.keySet())) cancel(id, null); io.terminate(); }
}
