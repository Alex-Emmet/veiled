package net.methanium.veiled.client.cartography;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.*;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler;
import net.methanium.veiled.network.history.HistoryRows;
import net.methanium.veiled.network.payload.cartography.PublishedCartographyProtocol.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class ClientCartographyCatalogueState {
    private static final long DECODED_BYTES = 16L * 1024 * 1024;
    private record CachedDocument(CartographyDefinition definition, long cost) {}
    private static final Map<CartographyDocumentKey, CachedDocument> documents = new LinkedHashMap<>(4, .75f, true);
    private static final Set<CartographyDocumentKey> documentKeys = new HashSet<>();
    private static HistoryRows<CartographyCatalogueEntry> entries = HistoryRows.empty();
    private static UUID catalogueEpoch;
    private static long revision = -1;
    private static long updates;
    private static long residentBytes;
    private static int nextPage;
    private static boolean catalogueComplete;
    private static Request request;
    private static CartographyFragmentAssembler transfer;
    private static String failure;
    private static long deadline;
    private ClientCartographyCatalogueState() {}
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Catalogue.TYPE, (p, c) -> c.client().execute(() -> catalogue(p)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Manifest.TYPE, (p, c) -> c.client().execute(() -> manifest(p)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Fragment.TYPE, (p, c) -> c.client().execute(() -> fragment(p)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Failure.TYPE, (p, c) -> c.client().execute(() -> {
            if (request != null && request.epoch().equals(p.epoch()) && request.requestId().equals(p.requestId())) { failure = p.errorKey(); transfer = null; }
        }));
    }
    public static List<CartographyCatalogueEntry> entries() {
        return entries;
    }
    public static long revision() { return updates; }
    public static CartographyDefinition document(CartographyDocumentKey key) {
        var cached = documents.get(key);
        return cached == null ? null : cached.definition();
    }
    public static String failure() {
        if (request != null && !documents.containsKey(request.key()) && System.nanoTime() >= deadline) failure = "screen.veiled.catalogue.timeout";
        return failure;
    }
    public static void open(CartographyDocumentKey key) {
        cancel(); failure = null;
        var room = ClientRoomState.view();
        if (room == null || !documentKeys.contains(key)) return;
        request = new Request(room.roomEpoch(), UUID.randomUUID(), key);
        deadline = System.nanoTime() + 40_000_000_000L;
        if (!documents.containsKey(key)) ClientPlayNetworking.send(request);
    }
    public static void cancel() {
        if (request != null && ClientRoomState.view() != null) ClientPlayNetworking.send(new Cancel(request.epoch(), request.requestId()));
        request = null; transfer = null; failure = null;
    }
    private static boolean epoch(UUID epoch) { return ClientRoomState.view() != null && ClientRoomState.view().roomEpoch().equals(epoch); }
    private static void catalogue(Catalogue incoming) {
        if (!epoch(incoming.epoch())) return;
        if (incoming.epoch().equals(catalogueEpoch) && incoming.revision() < revision) return;
        if (!incoming.epoch().equals(catalogueEpoch) || incoming.revision() != revision) {
            if (incoming.page() != 0) return;
            clearCatalogue();
            catalogueEpoch = incoming.epoch();
            revision = incoming.revision();
        }
        if (incoming.page() > nextPage || catalogueComplete && incoming.page() == nextPage) return;
        if (incoming.page() == nextPage) {
            for (var entry : incoming.entries()) {
                entries = entries.appended(entry);
                if (entry.document() != null) documentKeys.add(entry.document());
            }
            nextPage++;
            catalogueComplete = incoming.last();
            updates++;
        }
        ClientPlayNetworking.send(new CatalogueAck(incoming.epoch(), incoming.revision(), incoming.page()));
    }
    private static boolean matches(UUID epoch, UUID id, CartographyDocumentKey key) {
        return epoch(epoch) && request != null && request.epoch().equals(epoch) && request.requestId().equals(id) && request.key().equals(key);
    }
    private static void manifest(Manifest incoming) {
        if (!matches(incoming.epoch(), incoming.requestId(), incoming.key()) || transfer != null) return;
        transfer = new CartographyFragmentAssembler(incoming.key().sha256(), incoming.length(), incoming.fragments());
        deadline = System.nanoTime() + 40_000_000_000L;
    }
    private static void fragment(Fragment incoming) {
        if (!matches(incoming.epoch(), incoming.requestId(), incoming.key()) || transfer == null) return;
        try {
            boolean complete = transfer.accept(incoming.index(), incoming.bytes());
            deadline = System.nanoTime() + 40_000_000_000L;
            if (!complete) return;
            var completed = transfer; transfer = null;
            var captured = request; long generation = ClientRoomState.generation();
            ClientCartographyNetworking.decodeCompleted(completed, (document, error) -> {
                if (request != captured || generation != ClientRoomState.generation()) return;
                long cost = estimatedBytes(document);
                if (error != null || cost > DECODED_BYTES) { failure = "screen.veiled.catalogue.unavailable"; return; }
                var prior = documents.put(captured.key(), new CachedDocument(document, cost));
                if (prior != null) release(prior);
                residentBytes += cost;
                while (documents.size() > 2 || residentBytes > DECODED_BYTES) {
                    var key = documents.keySet().iterator().next();
                    release(documents.remove(key));
                }
            });
        } catch (RuntimeException error) { transfer = null; failure = "screen.veiled.catalogue.unavailable"; }
    }
    private static long estimatedBytes(CartographyDefinition document) {
        if (document == null) return Long.MAX_VALUE;
        return document.pages().stream().mapToLong(p -> 1024L + p.drawing().elements().size() * 1024L + p.hotspots().size() * 2048L
            + p.drawing().pixels().tiles().stream().mapToLong(t -> 128L + t.encodedBytes()).sum()).sum();
    }

    private static void release(CachedDocument cached) {
        residentBytes -= cached.cost();
        net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer.releaseDocument(cached.definition());
    }

    private static void clearCatalogue() {
        entries = HistoryRows.empty();
        documentKeys.clear();
        catalogueEpoch = null;
        revision = -1;
        nextPage = 0;
        catalogueComplete = false;
        updates++;
    }

    public static void clear() {
        request = null; transfer = null; failure = null;
        clearCatalogue();
        documents.values().forEach(ClientCartographyCatalogueState::release);
        documents.clear();
    }
}
