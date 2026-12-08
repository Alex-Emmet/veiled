package net.methanium.veiled.server.spatial;

import static net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.PAGE_SIZE;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.transport.OwnedResources;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;
import net.methanium.veiled.network.codec.cartography.CartographyCodec;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.*;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;
import net.methanium.veiled.network.view.cartography.CartographyDocumentKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

public final class PublishedCartographyService {
    private record Source(MapDefinition local, MapRelease release) {
        boolean pagedRemote() {
            return release != null && CartographyPreviewPages.ROOT_PATH.equals(release.preview().path());
        }
    }
    private record Index(List<MapDefinition> maps, MapFamily installedFamily) {}
    private record PageData(List<CartographyCatalogueEntry> rows, Map<CartographyDocumentKey, Source> sources,
                            String nextCursor, PageStatus status, EncodedRows encoded) {
        PageData(List<CartographyCatalogueEntry> rows, Map<CartographyDocumentKey, Source> sources,
                String nextCursor, PageStatus status) {
            this(rows, sources, nextCursor, status, rows.isEmpty() ? null : EncodedRows.prepare(rows));
        }
    }
    private static final class PageDelivery {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        final CatalogueRequest request;
        final long revision;
        WorldIoExecutor.CancellableSubmission<PageData> read;
        PageData page;
        long retryAfter, responseRevision;
        boolean sent, acknowledged;

        PageDelivery(ServerPlayer player, CatalogueRequest request, long revision) {
            this.player = player;
            this.connection = player.connection;
            this.request = request;
            this.revision = revision;
            this.responseRevision = revision;
        }
    }
    private record Preview(CartographyDefinition book, byte[] root) {}

    private static final class Transfer {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        final Request request;
        final Source source;
        final LiveMapPagesProtocol.Scope scope;
        final OwnedResources resources = new OwnedResources();
        final List<CompletableFuture<Void>> remoteReads = new ArrayList<>();
        final LiveMapDiagnostics diagnostics = new LiveMapDiagnostics();
        WorldIoExecutor.CancellableSubmission<Preview> read;
        WorldIoExecutor.CancellableSubmission<byte[]> page;
        LiveMapPagesProtocol.Request pageRequest;
        Preview content;
        boolean rootSent;

        Transfer(ServerPlayer player, Request request, Source source, long revision) {
            this.player = player;
            this.connection = player.connection;
            this.request = request;
            this.source = source;
            scope = new LiveMapPagesProtocol.Scope(request.epoch(), 1, revision, request.requestId());
        }

        void retainRemoteRead(WorldIoExecutor.CancellableSubmission<?> work) {
            if (!source.pagedRemote()) return;
            remoteReads.removeIf(CompletableFuture::isDone);
            remoteReads.add(work.workerFinished());
        }

        void closeRemoteSource() {
            CompletableFuture.allOf(remoteReads.toArray(CompletableFuture[]::new)).thenRun(resources::close);
        }
    }
    public record Inputs(net.minecraft.server.MinecraftServer server, boolean hosted,
            java.util.function.Supplier<java.util.Collection<MapDefinition>> maps,
            java.util.function.Function<String, MapDefinition> map,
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
    private final List<CompletableFuture<Void>> diagnosticRetirements = new ArrayList<>();
    private final java.util.Set<CompletableFuture<Void>> packageReads = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> requestedAt = new HashMap<>();
    private final Map<UUID, PageDelivery> deliveries = new HashMap<>();
    private Map<UUID, Boolean> access = Map.of();
    private List<MapDefinition> indexedMaps = List.of();
    private UUID indexEpoch;
    private MapRelease indexedRelease;
    private Index index = new Index(List.of(), null);
    private boolean indexing, closed;
    private long revision;
    private long configRevision = -1;
    private java.net.URI origin;

    public PublishedCartographyService(Inputs inputs) { this.inputs = inputs; }
    public void tick() {
        if (closed) return;
        long tick = inputs.server().getTickCount();
        UUID epoch = inputs.roomEpoch().get();
        var maps = List.copyOf(inputs.maps().get());
        var release = installedRelease();
        if (!indexing && (!epoch.equals(indexEpoch) || !sameMaps(maps, indexedMaps) || !Objects.equals(release, indexedRelease))) {
            rebuild(maps, epoch, release);
        }
        long config = inputs.configRevision().getAsLong();
        if (configRevision != config) { configRevision = config; revision++; }
        var nextAccess = new HashMap<UUID, Boolean>();
        for (var player : inputs.server().getPlayerList().getPlayers()) nextAccess.put(player.getUUID(), inputs.canEdit().test(player));
        if (!nextAccess.equals(access)) { access = Map.copyOf(nextAccess); revision++; }
        var online = nextAccess.keySet();
        requestedAt.keySet().retainAll(online);
        for (var delivery : List.copyOf(deliveries.values())) {
            if (!connected(delivery)) {
                discard(delivery);
                continue;
            }
            if (indexing) continue;
            if (delivery.revision != revision || delivery.request.revision() >= 0 && delivery.request.revision() != revision) {
                if (delivery.page == null || delivery.page.status() != PageStatus.STALE || delivery.responseRevision != revision) {
                    if (delivery.read != null) delivery.read.cancel();
                    delivery.page = new PageData(List.of(), Map.of(), null, PageStatus.STALE);
                    delivery.responseRevision = revision;
                    delivery.acknowledged = false;
                    delivery.sent = false;
                    delivery.retryAfter = 0;
                }
            } else if (delivery.page == null && delivery.read == null) {
                readPage(delivery);
            }
            if (delivery.page != null && !delivery.acknowledged && tick >= delivery.retryAfter) schedulePage(delivery);
        }
        for (var id : List.copyOf(transfers.keySet())) if (!online.contains(id)) cancel(id, null);
        for (var transfer : List.copyOf(transfers.values())) {
            if (!current(transfer)) {
                cancel(transfer.player.getUUID(), transfer.request.requestId());
                continue;
            }
            offerPreview(transfer);
        }
    }

    public void catalogue(ServerPlayer player, CatalogueRequest request) {
        UUID id = player.getUUID();
        if (closed || !inputs.roomEpoch().get().equals(request.epoch())
                || inputs.server().getPlayerList().getPlayer(id) != player) return;
        var existing = deliveries.get(id);
        if (existing != null) {
            if (connected(existing) && existing.request.requestId().equals(request.requestId())) return;
            discard(existing);
        }
        deliveries.put(id, new PageDelivery(player, request, revision));
    }

    private boolean connected(PageDelivery delivery) {
        var player = delivery.player;
        return !closed && deliveries.get(player.getUUID()) == delivery
            && inputs.server().getPlayerList().getPlayer(player.getUUID()) == player && player.connection == delivery.connection
            && inputs.roomEpoch().get().equals(delivery.request.epoch());
    }

    private void discard(PageDelivery delivery) {
        deliveries.remove(delivery.player.getUUID(), delivery);
        inputs.assets().cancel(delivery);
        if (delivery.read != null) delivery.read.cancel();
    }

    private void schedulePage(PageDelivery delivery) {
        var page = delivery.page;
        long responseRevision = delivery.responseRevision;
        long encodedBytes = page.encoded() == null ? 0 : page.encoded().byteLength();
        inputs.assets().offer(delivery, delivery.player, () -> Math.addExact(encodedBytes, 4096), sender -> {
            if (!connected(delivery) || indexing || delivery.acknowledged || delivery.page != page
                    || revision != responseRevision
                    || Boolean.TRUE.equals(access.get(delivery.player.getUUID())) != inputs.canEdit().test(delivery.player)) return false;

            String installedId = indexedRelease == null ? null : "release:" + indexedRelease.releaseId();
            String selectedMap = inputs.waitingMap().get();
            boolean canEdit = inputs.canEdit().test(delivery.player);
            var rows = page.rows().stream().map(e -> e.capabilities(
                inputs.hosted() ? e.id().equals(installedId) : e.packageAvailable() && e.mapId().equals(selectedMap),
                canEdit && e.packageAvailable() && e.compatible() && !inputs.hosted())).toList();
            sender.send(new Catalogue(delivery.request.epoch(), delivery.request.requestId(), responseRevision,
                page.status(), page.nextCursor(), rows, page.encoded()));
            delivery.sent = true;
            delivery.retryAfter = inputs.server().getTickCount() + 100;
            return false;
        });
    }

    public void acknowledge(ServerPlayer player, CatalogueAck ack) {
        var delivery = deliveries.get(player.getUUID());
        if (delivery == null || delivery.player != player || !connected(delivery) || !delivery.sent
                || !delivery.request.epoch().equals(ack.epoch()) || !delivery.request.requestId().equals(ack.requestId())
                || delivery.responseRevision != ack.revision()) return;
        delivery.acknowledged = true;
    }

    public void cancelCatalogue(ServerPlayer player, CatalogueCancel request) {
        var delivery = deliveries.get(player.getUUID());
        if (delivery != null && delivery.player == player && connected(delivery)
                && delivery.request.epoch().equals(request.epoch()) && delivery.request.requestId().equals(request.requestId())) {
            discard(delivery);
        }
    }

    private void readPage(PageDelivery delivery) {
        var local = index;
        var catalogueOrigin = origin;
        var installed = indexedRelease;
        var resources = new OwnedResources();
        delivery.read = io.submitCancellable(() -> {
            var request = delivery.request;
            String cursor = request.cursor();
            boolean remote = cursor != null && cursor.startsWith("r");
            if (!remote && (cursor != null || !local.maps().isEmpty() || catalogueOrigin == null)) {
                var page = localPage(delivery.revision, request, local, installed, catalogueOrigin != null);
                if (!page.rows().isEmpty() || !"r".equals(page.nextCursor())) return page;
            }
            if (catalogueOrigin == null) return new PageData(List.of(), Map.of(), null, PageStatus.STALE);

            try (var catalogue = new PublishedCatalogue(catalogueOrigin)) {
                resources.own(catalogue);
                var page = catalogue.versionPage(remote && cursor.length() > 1 ? cursor.substring(1) : null,
                    request.family(), null, request.search());
                var entries = new ArrayList<CartographyCatalogueEntry>(page.rows().size());
                var sources = new HashMap<CartographyDocumentKey, Source>();
                for (var family : page.rows()) {
                    var version = family.releases().getFirst();
                    var release = version.release();
                    if (release.equals(installed) && !local.maps().isEmpty()) continue;
                    var preview = release.preview();
                    var key = preview == null || preview.bytes() > PackageLimits.deployment().maximumFileBytes() ? null
                        : new CartographyDocumentKey("catalogue", release.selection().mapId(), release.releaseId(), preview.sha256());
                    if (key != null) sources.put(key, new Source(null, release));
                    boolean compatible = release.compatibility().canLoadOn(net.methanium.veiled.hosting.HostCompatibility.current(release.compatibility().requiredStemIds()));
                    entries.add(new CartographyCatalogueEntry("release:" + release.releaseId(), release.selection().mapId(), release.displayName(),
                        key, false, compatible, false, false, family.key(), version.versionLabel(), version.publicationSequence(), version.preferred()));
                }
                return new PageData(List.copyOf(entries), Map.copyOf(sources),
                    page.nextCursor() == null ? null : "r" + page.nextCursor(), PageStatus.AVAILABLE);
            } catch (PublishedCatalogue.RevisionChanged stale) {
                return new PageData(List.of(), Map.of(), null, PageStatus.STALE);
            }
        }, resources::close);
        delivery.read.completion().whenComplete((page, failure) -> inputs.server().execute(() -> {
            if (!connected(delivery) || delivery.revision != revision || delivery.page != null) return;
            delivery.read = null;
            delivery.page = failure == null ? page : new PageData(List.of(), Map.of(), null, PageStatus.UNAVAILABLE);
        }));
    }

    private static PageData localPage(long revision, CatalogueRequest request, Index local, MapRelease installed, boolean hasRelay) {
        String search = request.search().toLowerCase(java.util.Locale.ROOT);
        String binding = "l" + PackageHashes.sha256((revision + "\0" + search + "\0" + request.family())
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".";
        String cursor = request.cursor();
        if (cursor != null && !cursor.startsWith(binding)) return new PageData(List.of(), Map.of(), null, PageStatus.STALE);
        long offset = cursor == null ? 0 : Long.parseLong(cursor.substring(binding.length()));
        if (offset > local.maps().size()) return new PageData(List.of(), Map.of(), null, PageStatus.STALE);
        int from = Math.toIntExact(offset);
        int to = from + Math.min(PAGE_SIZE, local.maps().size() - from);
        String next = to < local.maps().size() ? binding + to : hasRelay ? "r" : null;

        var family = local.installedFamily();
        if (request.family() != null && (family == null || !request.family().equals(family.key()))) {
            return new PageData(List.of(), Map.of(), hasRelay ? "r" : null, PageStatus.AVAILABLE);
        }
        var entries = new ArrayList<CartographyCatalogueEntry>();
        var sources = new HashMap<CartographyDocumentKey, Source>();
        for (var map : local.maps().subList(from, to)) {
            if (!map.displayName().toLowerCase(java.util.Locale.ROOT).contains(search)) continue;
            CartographyDocumentKey key = null;
            if (map.cartography() != null) {
                try {
                    String hash = CartographyArchive.contentHash(map.cartography());
                    if (hash == null)
                        hash = CartographyCodec.inspect(map.cartography(), PackageLimits.deployment().maximumFileBytes()).sha256();
                    key = new CartographyDocumentKey(installed == null ? "published" : "installed", map.id(),
                        installed == null ? map.revision() + ":" + map.artifactRevision() : installed.selection().archiveSha256(), hash);
                    sources.put(key, new Source(map, null));
                } catch (java.io.IOException | RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Published map preview is unavailable for {}", map.id(), failure);
                }
            }

            String id = installed == null ? "local:" + map.id() : "release:" + installed.releaseId();
            boolean compatible = map.schemaVersion() == MapDefinition.CURRENT_SCHEMA;
            if (family == null) {
                entries.add(new CartographyCatalogueEntry(id, map.id(), map.displayName(), key, true, compatible, false, false));
            } else {
                var version = family.releases().getFirst();
                entries.add(new CartographyCatalogueEntry(id, map.id(), map.displayName(), key, true, compatible, false, false,
                    family.key(), version.versionLabel(), version.publicationSequence(), version.preferred()));
            }
        }
        return new PageData(List.copyOf(entries), Map.copyOf(sources), next, PageStatus.AVAILABLE);
    }

    private MapRelease installedRelease() {
        var lease = inputs.hosted() ? inputs.source().get() : null;
        if (lease == null || !lease.release().selection().equals(inputs.selection().get())) return null;
        return lease.release();
    }

    private void rebuild(List<MapDefinition> maps, UUID epoch, MapRelease installedRelease) {
        indexing = true;
        if (inputs.hosted() && origin == null) {
            try { origin = net.methanium.veiled.hosting.HostingConfiguration.load().catalogueBaseUri(); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Configured cartography catalogue could not be loaded", failure); }
        }
        var catalogueOrigin = origin;
        io.supply(() -> {
            MapFamily installedFamily = null;
            if (catalogueOrigin != null && installedRelease != null) {
                try (var catalogue = new PublishedCatalogue(catalogueOrigin)) {
                    installedFamily = catalogue.family(installedRelease);
                } catch (Exception unavailable) {
                    net.methanium.veiled.Veiled.LOGGER.debug("Installed cartography release provenance could not be loaded", unavailable);
                }
            }
            var ordered = maps.stream().sorted(Comparator.comparing(MapDefinition::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(MapDefinition::id)).toList();
            return new Index(ordered, installedFamily);
        }).whenComplete((next, failure) -> inputs.server().execute(() -> {
            if (closed) return;
            indexing = false;
            if (!epoch.equals(inputs.roomEpoch().get()) || !sameMaps(maps, List.copyOf(inputs.maps().get()))
                    || !Objects.equals(installedRelease, installedRelease())) return;
            if (failure != null) {
                net.methanium.veiled.Veiled.LOGGER.warn("Published cartography index failed", failure);
                return;
            }
            boolean sourceChanged = !epoch.equals(indexEpoch) || !sameMaps(next.maps(), index.maps())
                || !Objects.equals(indexedRelease, installedRelease);
            indexedMaps = maps;
            indexedRelease = installedRelease;
            indexEpoch = epoch;
            if (sourceChanged || !Objects.equals(next.installedFamily(), index.installedFamily())) { index = next; revision++; }
        }));
    }

    private static boolean sameMaps(List<MapDefinition> first, List<MapDefinition> second) {
        if (first.size() != second.size()) return false;
        for (int i = 0; i < first.size(); i++) {
            if (first.get(i) != second.get(i)) return false;
        }
        return true;
    }

    private Source source(ServerPlayer player, CartographyDocumentKey key) {
        if (indexing || !inputs.roomEpoch().get().equals(indexEpoch)) return null;
        var delivery = deliveries.get(player.getUUID());
        var source = delivery != null && delivery.player == player && connected(delivery) && delivery.revision == revision && delivery.page != null
            ? delivery.page.sources().get(key) : null;
        if (source != null && source.local() != null && inputs.map().apply(source.local().id()) != source.local()) return null;
        return source;
    }

    public void request(ServerPlayer player, Request request) {
        if (closed || !inputs.roomEpoch().get().equals(request.epoch()) || inputs.server().getPlayerList().getPlayer(player.getUUID()) != player) return;
        if (!ServerPlayNetworking.canSend(player, LiveMapPagesProtocol.Root.TYPE)
                || !ServerPlayNetworking.canSend(player, LiveMapPagesProtocol.Reply.TYPE)) {
            if (ServerPlayNetworking.canSend(player, Failure.TYPE)) unavailable(player, request);
            return;
        }
        var source = source(player, request.key());
        long tick = inputs.server().getTickCount(); UUID id = player.getUUID();
        long preparing = transfers.values().stream().filter(transfer -> transfer.player != player && transfer.read != null).count();
        if (source == null || tick - requestedAt.getOrDefault(id, Long.MIN_VALUE / 2) < 10 || preparing >= 2) {
            unavailable(player, request);
            return;
        }
        var lease = retainInstalled(source);
        if (lease == null && needsInstalledLease(source)) {
            unavailable(player, request);
            return;
        }
        var localBook = holdLocalBook(source, lease);
        if (localBook == null && source.local() != null) {
            unavailable(player, request);
            return;
        }
        requestedAt.put(id, tick); cancel(id, null);
        var transfer = new Transfer(player, request, source, revision);
        transfers.put(id, transfer);
        var resources = new OwnedResources();
        var catalogueOrigin = origin;
        transfer.read = io.submitCancellable(() -> {
            CartographyDefinition book;
            if (localBook != null) book = localBook.document();
            else if (source.pagedRemote()) {
                var catalogue = transfer.resources.own(new PublishedCatalogue(Objects.requireNonNull(catalogueOrigin)));
                book = transfer.resources.own(catalogue.openPagedPreview(source.release())).document();
            }
            else try (var catalogue = new PublishedCatalogue(Objects.requireNonNull(catalogueOrigin))) {
                resources.own(catalogue);
                book = catalogue.legacyPreviewSource(source.release());
            }
            return new Preview(book, LiveMapPagesCodec.root(book));
        }, resources::close);
        transfer.retainRemoteRead(transfer.read);
        releaseAfterRead(lease, localBook, transfer.read.workerFinished());
        transfer.read.completion().whenComplete((content, failure) -> inputs.server().execute(() -> {
            if (!current(transfer)) return;
            transfer.read = null;
            if (failure == null) transfer.content = content;
            else {
                cancel(id, request.requestId());
                unavailable(player, request);
            }
        }));
    }

    private boolean current(Transfer transfer) {
        var player = transfer.player;
        var id = player.getUUID();
        return !closed && transfers.get(id) == transfer && inputs.server().getPlayerList().getPlayer(id) == player
            && player.connection == transfer.connection && inputs.roomEpoch().get().equals(transfer.request.epoch())
            && transfer.scope.revision() == revision && source(player, transfer.request.key()) == transfer.source
            && (!needsInstalledLease(transfer.source) || installedSource(transfer.source) != null);
    }

    private void unavailable(ServerPlayer player, Request request) {
        inputs.packets().send(player, new Failure(request.epoch(), request.requestId(), "screen.veiled.catalogue.unavailable"));
    }

    private boolean needsInstalledLease(Source source) {
        return inputs.hosted() && source.local() != null;
    }

    private InstalledPackageRegistry.Lease installedSource(Source source) {
        var installed = inputs.source().get();
        return installed != null && installed.definition() == source.local() ? installed : null;
    }

    private InstalledPackageRegistry.Lease retainInstalled(Source source) {
        if (!needsInstalledLease(source)) return null;
        var installed = installedSource(source);
        if (installed == null) return null;
        try {
            return installed.retain();
        } catch (IllegalStateException retired) {
            return null;
        }
    }

    private CartographyReadLease holdLocalBook(Source source, InstalledPackageRegistry.Lease installed) {
        if (source.local() == null) return null;
        try {
            return CartographyReadLease.retainDocument(source.local().cartography());
        } catch (CartographyReadLease.BackingRetired retired) {
            releaseAfterRead(installed, null, CompletableFuture.completedFuture(null));
            return null;
        } catch (RuntimeException | Error failure) {
            releaseAfterRead(installed, null, CompletableFuture.completedFuture(null));
            throw failure;
        }
    }

    private void releaseAfterRead(InstalledPackageRegistry.Lease lease, CartographyReadLease book, CompletableFuture<Void> finished) {
        if (lease == null && book == null) return;
        var bookRelease = book == null ? finished : finished.thenCompose(ignored -> book.retire());
        var release = lease == null ? bookRelease : bookRelease.thenCompose(ignored -> lease.requestRelease());
        packageReads.add(release);
        release.whenComplete((ignored, failure) -> {
            if (failure == null) packageReads.remove(release);
            else net.methanium.veiled.Veiled.LOGGER.warn("Could not release published cartography package", failure);
        });
    }

    private void offerPreview(Transfer transfer) {
        if (transfer.content == null) return;
        if (!transfer.rootSent) {
            var root = transfer.content.root();
            inputs.assets().offer(transfer, transfer.player, () -> root.length + 512, sender -> {
                if (!current(transfer)) return false;
                sender.send(new LiveMapPagesProtocol.Root(transfer.scope, root));
                transfer.rootSent = true;
                return false;
            });
            return;
        }

        var work = transfer.page;
        if (work == null || !work.workerFinished().isDone()) return;
        var request = transfer.pageRequest;
        byte[] bytes = work.completion().exceptionally(failure -> new byte[0]).join();
        inputs.assets().offer(transfer, transfer.player, () -> bytes.length + 512, sender -> {
            if (!current(transfer) || transfer.page != work) return false;
            sender.send(new LiveMapPagesProtocol.Reply(request.scope(), request.view(), request.generation(), request.serial(), bytes));
            transfer.page = null;
            transfer.pageRequest = null;
            return false;
        });
    }

    public boolean requestPage(ServerPlayer player, LiveMapPagesProtocol.Request request) {
        if (!inputs.roomEpoch().get().equals(request.scope().context())) return false;
        var transfer = transfers.get(player.getUUID());
        if (transfer == null || transfer.player != player || !transfer.scope.equals(request.scope())) return true;
        if (!current(transfer)) {
            cancel(player.getUUID(), transfer.request.requestId());
            return true;
        }
        if (!transfer.rootSent || transfer.page != null) return true;
        if (request.query() instanceof LiveMapPagesProtocol.Location) return true;
        var lease = retainInstalled(transfer.source);
        if (lease == null && needsInstalledLease(transfer.source)) {
            cancel(player.getUUID(), transfer.request.requestId());
            return true;
        }

        var localBook = holdLocalBook(transfer.source, lease);
        if (localBook == null && transfer.source.local() != null) {
            cancel(player.getUUID(), transfer.request.requestId());
            return true;
        }
        var book = transfer.content.book();
        boolean diagnostic = request.query() instanceof LiveMapPagesProtocol.Diagnostics;
        MapPage page;
        try {
            page = diagnostic ? null : book.page(request.page());
        } catch (RuntimeException | Error failure) {
            releaseAfterRead(lease, localBook, CompletableFuture.completedFuture(null));
            throw failure;
        }
        if (!diagnostic && page == null) {
            releaseAfterRead(lease, localBook, CompletableFuture.completedFuture(null));
            return true;
        }
        var cancellation = new IoCancellation();
        var work = CartographyEncoding.viewport(inputs.server()).submitCancellable(() -> switch (request.query()) {
            case LiveMapPagesProtocol.Headers headers -> LiveMapPagesCodec.headers(book, headers);
            case LiveMapPagesProtocol.Header header -> LiveMapPagesCodec.header(book, header);
            case LiveMapPagesProtocol.Raster raster -> LiveMapPagesCodec.raster(page, raster);
            case LiveMapPagesProtocol.Overlay overlay -> LiveMapPagesCodec.overlays(page, overlay);
            case LiveMapPagesProtocol.HotspotHit hit -> LiveMapPagesCodec.hotspotHit(page, hit);
            case LiveMapPagesProtocol.Connections links ->
                LiveMapPagesCodec.connections(book.indexedPages().connections(page.id(), links.offset(), links.limit()));
            case LiveMapPagesProtocol.Diagnostics query ->
                transfer.diagnostics.read(book, query, cancellation, transfer.source.pagedRemote());
            case LiveMapPagesProtocol.Location ignored -> throw new IllegalArgumentException("Catalogue preview has no world position");
        }, cancellation::request);
        releaseAfterRead(lease, localBook, work.workerFinished());
        if (work.admitted()) {
            transfer.diagnostics.retain(work.workerFinished());
            transfer.retainRemoteRead(work);
            transfer.pageRequest = request;
            transfer.page = work;
        }
        return true;
    }

    public boolean cancelPage(ServerPlayer player, LiveMapPagesProtocol.Cancel cancel) {
        if (!inputs.roomEpoch().get().equals(cancel.scope().context())) return false;
        var transfer = transfers.get(player.getUUID());
        if (transfer != null && transfer.player == player && transfer.scope.equals(cancel.scope()) && current(transfer)) {
            var request = transfer.pageRequest;
            if (request != null && request.view().equals(cancel.view())
                    && request.generation() == cancel.generation() && request.serial() == cancel.serial()) {
                transfer.page.cancel();
                transfer.page = null;
                transfer.pageRequest = null;
                inputs.assets().cancel(transfer);
            }
        }
        return true;
    }

    public void cancel(ServerPlayer player, Cancel request) {
        if (inputs.roomEpoch().get().equals(request.epoch())) cancel(player.getUUID(), request.requestId());
    }

    void cancel(UUID player, UUID request) {
        var transfer = transfers.get(player);
        if (transfer == null || request != null && !request.equals(transfer.request.requestId())) return;
        transfers.remove(player);
        inputs.assets().cancel(transfer);
        if (transfer.read != null) transfer.read.cancel();
        if (transfer.page != null) transfer.page.cancel();
        transfer.closeRemoteSource();
        diagnosticRetirements.removeIf(CompletableFuture::isDone);
        diagnosticRetirements.add(transfer.diagnostics.retire());
    }
    private CompletableFuture<Void> shutdown;

    public CompletableFuture<Void> close() {
        if (shutdown == null) {
            closed = true;
            for (var delivery : List.copyOf(deliveries.values())) discard(delivery);
            for (UUID id : List.copyOf(transfers.keySet())) cancel(id, null);
            shutdown = io.terminate().thenCompose(ignored -> CompletableFuture.allOf(packageReads.toArray(CompletableFuture[]::new)))
                .thenCompose(ignored -> CompletableFuture.allOf(diagnosticRetirements.toArray(CompletableFuture[]::new)));
        }
        return shutdown.copy();
    }
}
