package net.methanium.veiled.client.cartography;

import java.util.function.Predicate;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Reply;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Root;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Scope;

final class ClientPagedCartography {
    private Scope scope;
    private LiveMapPagesCodec.RootDocument root;
    private ClientLiveMapViewport viewport;

    Scope scope() { return scope; }

    CartographyDefinition book() { return root == null ? null : root.book(); }
    MapPage page(String id) { return viewport == null ? root.book().page(id) : viewport.header(id); }

    void install(Root incoming) {
        clear();
        scope = incoming.scope();
        root = LiveMapPagesCodec.readRoot(incoming.bytes());
    }

    ClientLiveMapViewport openViewport(Runnable changed, Predicate<Scope> current) {
        if (root == null || !current.test(scope)) return null;
        if (viewport != null) closeViewport(viewport);
        var ticket = scope;
        viewport = new ClientLiveMapViewport(ticket, root, changed, () -> ticket.equals(scope) && current.test(ticket));
        return viewport;
    }

    void closeViewport(ClientLiveMapViewport closed) {
        closed.close();
        if (viewport == closed) viewport = null;
    }

    void receive(Reply reply) {
        if (viewport != null && reply.scope().equals(scope)) viewport.receive(reply);
    }

    void clear() {
        if (viewport != null) closeViewport(viewport);
        scope = null;
        root = null;
    }
}
