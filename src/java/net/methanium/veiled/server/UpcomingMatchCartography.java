package net.methanium.veiled.server;

import static net.methanium.veiled.network.payload.cartography.CartographyManifestPayload.PREVIEW;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.cartography.UpcomingCartographyUnavailablePayload;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.*;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.server.spatial.CartographyEncoding;
import net.methanium.veiled.server.spatial.LiveMapPageRequest;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;

final class UpcomingMatchCartography {
    private final MinecraftServer server;
    private final Supplier<MapDefinition> selectedMap;
    private final Supplier<ResolvedMatchSource> retainSource;
    private final Predicate<UUID> editing;
    private final Predicate<Level> activeLevel;
    private final AssetSendScheduler assets;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private long sequence;
    private MapDefinition selected;
    private WorldIoExecutor.CancellableSubmission<Document> preparing;
    private Document document;
    private boolean failed;

    private static final class Document {
        final CartographyDefinition book;
        final byte[] root;
        byte[] diagnostics;

        Document(CartographyDefinition book) {
            this.book = book;
            root = LiveMapPagesCodec.root(book);
        }

        byte[] readPage(MapPage page, Query query) {
            return switch (query) {
                case Headers headers -> LiveMapPagesCodec.headers(book, headers);
                case Header header -> LiveMapPagesCodec.header(book, header);
                case Diagnostics ignored -> {
                    if (diagnostics == null) diagnostics = LiveMapPagesCodec.diagnostics(book);
                    yield diagnostics;
                }
                case Connections links -> LiveMapPagesCodec.connections(
                    book.indexedPages().connections(page.id(), links.offset(), links.limit()));
                case Overlay overlay -> LiveMapPagesCodec.overlays(page, overlay);
                case HotspotHit hit -> LiveMapPagesCodec.hotspotHit(page, hit);
                case Raster raster -> LiveMapPagesCodec.raster(page, raster);
                case Location ignored -> throw new IllegalArgumentException("Upcoming map preview has no world position");
            };
        }
    }

    private static final class Delivery {
        final ServerPlayer player;
        final ServerGamePacketListenerImpl connection;
        final Scope scope;
        final LiveMapPageRequest page = new LiveMapPageRequest();
        boolean announced;

        Delivery(ServerPlayer player, Scope scope) {
            this.player = player;
            this.connection = player.connection;
            this.scope = scope;
        }
    }

    UpcomingMatchCartography(MinecraftServer server, Supplier<MapDefinition> selectedMap,
            Supplier<ResolvedMatchSource> retainSource, Predicate<UUID> editing, Predicate<Level> activeLevel,
            AssetSendScheduler assets) {
        this.server = server;
        this.selectedMap = selectedMap;
        this.retainSource = retainSource;
        this.editing = editing;
        this.activeLevel = activeLevel;
        this.assets = assets;
    }

    void tick() {
        var map = selectedMap.get();
        if (selected != map) {
            deliveries.values().forEach(this::retire);
            deliveries.clear();
            if (preparing != null) preparing.cancel();
            preparing = null;
            document = null;
            failed = false;
            selected = map;
        }

        deliveries.values().removeIf(delivery -> {
            if (eligible(delivery.player) && connected(delivery)) return false;
            retire(delivery);
            return true;
        });

        for (var player : server.getPlayerList().getPlayers()) {
            if (eligible(player)) deliveries.computeIfAbsent(player.getUUID(), ignored ->
                new Delivery(player, new Scope(PREVIEW, ++sequence, map == null ? 0 : map.revision(), UUID.randomUUID())));
        }
        if (deliveries.isEmpty()) return;

        if (map != null && map.hasCartography() && document == null && !failed) prepare(map);
        for (var delivery : deliveries.values()) offer(delivery);
    }

    private void prepare(MapDefinition map) {
        if (preparing == null) {
            var lease = retain(map);
            var work = CartographyEncoding.viewport(server).submitCancellable(() -> new Document(map.cartography()), () -> {});
            releaseAfterWorker(lease, work.workerFinished());
            if (work.admitted()) preparing = work;
        } else if (preparing.workerFinished().isDone()) {
            try {
                document = preparing.completion().join();
            } catch (CompletionException | CancellationException failure) {
                failed = true;
                Veiled.LOGGER.warn("Unable to read upcoming map metadata for {}", map.id(), failure);
            } finally {
                preparing = null;
            }
        }
    }

    private boolean eligible(ServerPlayer player) {
        return player.connection != null && !editing.test(player.getUUID()) && !activeLevel.test(player.level())
            && ServerPlayNetworking.canSend(player, Root.TYPE)
            && ServerPlayNetworking.canSend(player, Reply.TYPE)
            && ServerPlayNetworking.canSend(player, UpcomingCartographyUnavailablePayload.TYPE);
    }

    private boolean connected(Delivery delivery) {
        return server.getPlayerList().getPlayer(delivery.player.getUUID()) == delivery.player
            && delivery.player.connection == delivery.connection;
    }

    private boolean current(Delivery delivery, Document expected) {
        return deliveries.get(delivery.player.getUUID()) == delivery && connected(delivery)
            && eligible(delivery.player) && document == expected && selectedMap.get() == selected;
    }

    private void offer(Delivery delivery) {
        var source = document;
        if (!delivery.announced) {
            if (source != null) {
                assets.offer(delivery, delivery.player, () -> source.root.length + 512, sender -> {
                    if (!current(delivery, source)) return false;
                    sender.send(new Root(delivery.scope, source.root));
                    delivery.announced = true;
                    return false;
                });
            } else if (failed || selected == null || !selected.hasCartography()) {
                sendUnavailable(delivery);
                delivery.announced = true;
            }
            return;
        }

        delivery.page.offer(assets, delivery, delivery.player, () -> current(delivery, source));
    }

    void request(ServerPlayer player, Request request) {
        var delivery = deliveries.get(player.getUUID());
        var source = document;
        if (source == null || !matches(player, request.scope(), delivery) || !delivery.page.canAdmit(server.getTickCount())
                || request.query() instanceof Location) return;
        var page = source.book.page(request.page());
        if (page == null) return;

        var lease = retain(selected);
        var finished = delivery.page.submit(server, request, () -> source.readPage(page, request.query()),
            failure -> Veiled.LOGGER.warn("Unable to read upcoming map page {}", request.page(), failure));
        releaseAfterWorker(lease, finished);
    }

    private ResolvedMatchSource retain(MapDefinition expected) {
        var lease = retainSource.get();
        if (lease == null || lease.definition() == expected) return lease;
        lease.close();
        throw new IllegalStateException("Selected upcoming map source changed during admission");
    }

    private static void releaseAfterWorker(ResolvedMatchSource lease, CompletableFuture<Void> finished) {
        if (lease == null) return;
        finished.thenRun(() -> {
            try { lease.close(); }
            catch (RuntimeException failure) { Veiled.LOGGER.warn("Unable to release upcoming map source", failure); }
        });
    }

    void cancel(ServerPlayer player, Cancel cancel) {
        var delivery = deliveries.get(player.getUUID());
        if (matches(player, cancel.scope(), delivery) && delivery.page.cancel(cancel)) assets.cancel(delivery);
    }

    private boolean matches(ServerPlayer player, Scope scope, Delivery delivery) {
        return delivery != null && delivery.player == player && delivery.announced && delivery.scope.equals(scope)
            && current(delivery, document);
    }

    private void retire(Delivery delivery) {
        assets.cancel(delivery);
        delivery.page.cancel();
        if (delivery.announced && connected(delivery)) sendUnavailable(delivery);
    }

    private static void sendUnavailable(Delivery delivery) {
        ServerPlayNetworking.send(delivery.player, new UpcomingCartographyUnavailablePayload(delivery.scope.sequence()));
    }
}
