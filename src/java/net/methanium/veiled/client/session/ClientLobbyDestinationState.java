package net.methanium.veiled.client.session;

import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.spatial.LobbyDestinationsPayload;
import net.methanium.veiled.network.payload.spatial.SelectLobbyDestinationPayload;
import net.methanium.veiled.network.view.LobbyDestinationView;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;

public final class ClientLobbyDestinationState {
    private static LobbyDestinationsPayload projection;
    private static String selected;

    private ClientLobbyDestinationState() {}

    public static List<LobbyDestinationView> destinations() {
        return projection == null ? List.of() : projection.destinations();
    }

    public static String selected() { return selected; }

    public static void receive(LobbyDestinationsPayload next) {
        if (!ClientSpatialState.matches(new SpatialContextId(next.contextId()), next.contextSequence())) return;
        var context = ClientSpatialState.context();
        if (context.kind() != SpatialContextKind.PUBLIC_LOBBY || !context.mapId().equals(next.mapId())
                || context.metadataRevision() != next.metadataRevision()) return;
        projection = next;
        if (selected != null && destinations().stream().noneMatch(row -> row.id().equals(selected))) selected = null;
    }

    public static void select(String id) {
        if (projection == null || destinations().stream().noneMatch(row -> row.id().equals(id))
                || !ClientPlayNetworking.canSend(SelectLobbyDestinationPayload.TYPE)) return;
        ClientPlayNetworking.send(new SelectLobbyDestinationPayload(projection.contextId(), projection.contextSequence(),
            projection.metadataRevision(), id));
        selected = id;
    }

    static void clear() {
        projection = null;
        selected = null;
    }
}
