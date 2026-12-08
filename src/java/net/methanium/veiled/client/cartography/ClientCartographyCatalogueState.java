package net.methanium.veiled.client.cartography;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.*;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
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
    private static List<CartographyCatalogueEntry> entries = List.of();
    private static final List<String> previousCursors = new ArrayList<>();
    private static CatalogueRequest catalogueRequest;
    private static String cursor, nextCursor, catalogueFailure;
    private static int turn;
    private static boolean loading;
    private static long revision = -1;
    private static long updates, pageRevision, retryAt, catalogueDeadline;
    private static Request request;
    private static final ClientPagedCartography pages = new ClientPagedCartography();
    private static String failure;
    private static long deadline;
    private ClientCartographyCatalogueState() {}
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Catalogue.TYPE, (p, c) -> c.client().execute(() -> catalogue(p)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(Failure.TYPE, (p, c) -> c.client().execute(() -> {
            if (matches(p.epoch(), p.requestId())) failure = p.errorKey();
        }));
    }
    public static List<CartographyCatalogueEntry> entries() {
        return entries;
    }
    public static long revision() { return updates; }
    public static long pageRevision() { return pageRevision; }
    public static boolean browsing() { return catalogueRequest != null && epoch(catalogueRequest.epoch()); }
    public static boolean loading() { return loading; }
    public static String catalogueFailure() { return catalogueFailure; }
    public static boolean hasPreviousPage() { return !loading && !previousCursors.isEmpty(); }
    public static boolean hasNextPage() { return !loading && nextCursor != null; }

    public static void browse(String query, MapFamilyKey family) {
        clearCatalogue();
        turn = 0;
        requestPage(-1, null, query, family);
    }

    public static void turnPage(boolean forward) {
        if (!browsing() || (forward ? !hasNextPage() : !hasPreviousPage())) return;
        turn = forward ? 1 : -1;
        requestPage(revision, forward ? nextCursor : previousCursors.getLast(), catalogueRequest.search(), catalogueRequest.family());
    }

    public static void retryCatalogue() {
        if (browsing() && catalogueFailure != null) {
            requestPage(catalogueRequest.revision(), catalogueRequest.cursor(), catalogueRequest.search(), catalogueRequest.family());
        }
    }

    private static void requestPage(long expected, String cursor, String search, MapFamilyKey family) {
        var room = ClientRoomState.view();
        if (room == null) return;
        catalogueRequest = new CatalogueRequest(room.roomEpoch(), UUID.randomUUID(), expected, cursor, search, family);
        catalogueFailure = null;
        loading = true;
        long now = System.nanoTime();
        catalogueDeadline = now + 40_000_000_000L;
        sendCatalogueRequest(now);
        updates++;
    }

    public static void tickCatalogue() {
        if (!loading || !browsing()) return;
        long now = System.nanoTime();
        if (now - catalogueDeadline >= 0) {
            loading = false;
            catalogueFailure = "screen.veiled.catalogue.timeout";
            updates++;
        } else if (now - retryAt >= 0) {
            sendCatalogueRequest(now);
        }
    }

    private static void sendCatalogueRequest(long now) {
        retryAt = now + 5_000_000_000L;
        ClientPlayNetworking.send(catalogueRequest);
    }

    public static void stopBrowsing() {
        if (browsing()) ClientPlayNetworking.send(new CatalogueCancel(catalogueRequest.epoch(), catalogueRequest.requestId()));
        clearCatalogue();
    }

    public static CartographyDefinition document(CartographyDocumentKey key) {
        return request != null && request.key().equals(key) && current(pages.scope()) ? pages.book() : null;
    }
    public static String failure() {
        if (request != null && pages.book() == null && System.nanoTime() >= deadline && failure == null) {
            cancel();
            failure = "screen.veiled.catalogue.timeout";
        }
        return failure;
    }
    public static void open(CartographyDocumentKey key) {
        cancel();
        var room = ClientRoomState.view();
        if (room == null || loading || catalogueFailure != null || entries.stream().noneMatch(row -> key.equals(row.document()))) return;
        if (!ClientPlayNetworking.canSend(Request.TYPE) || !ClientPlayNetworking.canSend(LiveMapPagesProtocol.Request.TYPE)) {
            failure = "screen.veiled.catalogue.unavailable";
            return;
        }
        request = new Request(room.roomEpoch(), UUID.randomUUID(), key);
        deadline = System.nanoTime() + 40_000_000_000L;
        ClientPlayNetworking.send(request);
    }
    public static void cancel() {
        if (request != null && epoch(request.epoch()) && ClientPlayNetworking.canSend(Cancel.TYPE))
            ClientPlayNetworking.send(new Cancel(request.epoch(), request.requestId()));
        resetDocument();
    }
    private static void resetDocument() {
        pages.clear();
        request = null;
        failure = null;
    }
    private static boolean epoch(UUID epoch) { return ClientRoomState.view() != null && ClientRoomState.view().roomEpoch().equals(epoch); }
    private static void catalogue(Catalogue incoming) {
        if (!browsing() || !epoch(incoming.epoch()) || !catalogueRequest.requestId().equals(incoming.requestId())
                || incoming.revision() < revision) return;
        ClientPlayNetworking.send(new CatalogueAck(incoming.epoch(), incoming.requestId(), incoming.revision()));
        if (incoming.status() == PageStatus.STALE) {
            cancel();
            browse(catalogueRequest.search(), catalogueRequest.family());
            return;
        }
        if (!loading) return;
        loading = false;
        boolean emptyPageWithCursor = turn >= 0 && incoming.entries().isEmpty() && incoming.nextCursor() != null;
        if (incoming.status() == PageStatus.UNAVAILABLE
                || emptyPageWithCursor && Objects.equals(catalogueRequest.cursor(), incoming.nextCursor())) {
            catalogueFailure = "screen.veiled.catalogue.unavailable";
            updates++;
            return;
        }

        if (emptyPageWithCursor) {
            revision = incoming.revision();
            long deadline = catalogueDeadline;
            requestPage(revision, incoming.nextCursor(), catalogueRequest.search(), catalogueRequest.family());
            catalogueDeadline = deadline;
            return;
        }

        if (turn > 0) previousCursors.add(cursor);
        if (turn < 0) previousCursors.removeLast();
        turn = 0;
        catalogueFailure = null;
        cursor = catalogueRequest.cursor();
        nextCursor = incoming.nextCursor();
        entries = incoming.entries();
        revision = incoming.revision();
        pageRevision++;
        updates++;
    }
    private static boolean matches(UUID epoch, UUID id) {
        return request != null && epoch(epoch) && request.epoch().equals(epoch) && request.requestId().equals(id);
    }

    private static boolean current(LiveMapPagesProtocol.Scope ticket) {
        return ticket != null && ticket.equals(pages.scope()) && pages.book() != null && failure == null && revision == ticket.revision()
            && matches(ticket.context(), ticket.document());
    }

    static boolean receive(LiveMapPagesProtocol.Root incoming) {
        var ticket = incoming.scope();
        if (!matches(ticket.context(), ticket.document())) return false;
        if (pages.scope() == null && failure == null && ticket.revision() == revision) {
            try {
                pages.install(incoming);
            } catch (RuntimeException invalid) {
                failure = "screen.veiled.catalogue.unavailable";
            }
        }
        return true;
    }

    static boolean receive(LiveMapPagesProtocol.Reply reply) {
        if (!matches(reply.scope().context(), reply.scope().document())) return false;
        pages.receive(reply);
        return true;
    }

    public static ClientLiveMapViewport openViewport(CartographyDocumentKey key, Runnable changed) {
        if (document(key) == null) return null;
        return pages.openViewport(changed, ClientCartographyCatalogueState::current);
    }

    public static void closeViewport(ClientLiveMapViewport closed) {
        pages.closeViewport(closed);
    }

    private static void clearCatalogue() {
        catalogueRequest = null;
        entries = List.of();
        previousCursors.clear();
        cursor = nextCursor = catalogueFailure = null;
        turn = 0;
        loading = false;
        revision = -1;
        pageRevision++;
        updates++;
    }

    public static void clear() {
        resetDocument();
        clearCatalogue();
    }
}
