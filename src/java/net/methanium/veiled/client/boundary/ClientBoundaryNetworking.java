package net.methanium.veiled.client.boundary;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.network.payload.spatial.BoundaryManifestPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPagePayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryProtocolV2Payload;
import net.methanium.veiled.network.payload.spatial.BoundaryProtocolPayload;

public final class ClientBoundaryNetworking {
    private ClientBoundaryNetworking() {}

    public static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(BoundaryProtocolPayload.TYPE, (payload, context) -> {});
        ClientConfigurationNetworking.registerGlobalReceiver(BoundaryProtocolV2Payload.TYPE, (payload, context) -> {});
        ClientPayloadDispatch.register(BoundaryManifestPayload.TYPE, (payload, context) -> ClientBoundaryTransfer.receive(payload));
        ClientPayloadDispatch.register(BoundaryPagePayload.TYPE, (payload, context) -> ClientBoundaryTransfer.receive(payload));
        ClientTickEvents.END_CLIENT_TICK.register(client -> ClientBoundaryTransfer.tick());
        // The dispatcher applies on the client thread only while the receiving connection still owns the session.
        ClientPayloadDispatch.register(BoundaryPayload.TYPE, (payload, context) -> ClientSpatialState.receive(payload.update()));
    }
}
