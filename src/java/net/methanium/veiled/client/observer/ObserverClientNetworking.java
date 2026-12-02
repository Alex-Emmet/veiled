package net.methanium.veiled.client.observer;

import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;

public final class ObserverClientNetworking {
    private ObserverClientNetworking() {}
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (context.client().gui.screen() instanceof ObserverInventoryScreen inventory) inventory.receive(payload);
            }));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(ObserverMeetingPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientObserverMeetingState.receive(payload)));
    }
}
