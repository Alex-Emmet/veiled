package net.methanium.veiled.client.boundary;

import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryProtocolPayload;

public final class ClientBoundaryNetworking {
    private ClientBoundaryNetworking() {}

    public static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(BoundaryProtocolPayload.TYPE, (payload, context) -> {});
        // The dispatcher applies on the client thread only while the receiving connection still owns the session.
        ClientPayloadDispatch.register(BoundaryPayload.TYPE, (payload, context) -> ClientSpatialState.receive(payload.update()));
    }
}
