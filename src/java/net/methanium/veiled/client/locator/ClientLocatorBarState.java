package net.methanium.veiled.client.locator;

import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload;

/** Only server snapshots select a presentation. No snapshot means unmodified vanilla rendering. */
public final class ClientLocatorBarState {
    private static LocatorPresentationPayload presentation;

    private ClientLocatorBarState() {}

    public static LocatorPresentationPayload presentation() { return presentation; }
    public static void receive(LocatorPresentationPayload value) { presentation = value; }
    public static void ended(UUID matchId) {
        if (presentation != null && presentation.matchId().equals(matchId)) clear();
    }
    public static void clear() { presentation = null; }
}
