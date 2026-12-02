package net.methanium.veiled.client.network;

import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemRequestIds;

public final class ClientItemRequestIds {
    private static long serverMillis;
    private static long anchorNanos;

    private ClientItemRequestIds() {}

    static void bind(long timestamp) {
        serverMillis = timestamp;
        anchorNanos = System.nanoTime();
    }

    static void clear() {
        serverMillis = 0;
        anchorNanos = 0;
    }

    public static UUID create() {
        return serverMillis == 0 ? ItemRequestIds.create()
            : ItemRequestIds.createAt(serverMillis + (System.nanoTime() - anchorNanos) / 1_000_000L);
    }
}
