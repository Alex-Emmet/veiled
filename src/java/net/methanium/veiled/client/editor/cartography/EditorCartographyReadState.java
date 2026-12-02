package net.methanium.veiled.client.editor.cartography;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

final class EditorCartographyReadState<T extends CustomPacketPayload> {
    private static final long TIMEOUT = 5_000_000_000L;
    private T pending;
    private long deadline;
    private int attempts;
    private boolean decoding;

    T pending() { return pending; }
    boolean exhausted() { return pending == null && attempts >= 3; }

    boolean begin(CustomPacketPayload.Type<T> type) {
        if (decoding || System.nanoTime() < deadline || !ClientPlayNetworking.canSend(type)) return false;
        pending = null;
        return true;
    }

    void send(T request) {
        pending = request;
        deadline = System.nanoTime() + TIMEOUT;
        attempts++;
        ClientPlayNetworking.send(request);
    }

    boolean beginDecode(T request) {
        if (decoding || !request.equals(pending)) return false;
        decoding = true;
        return true;
    }

    boolean complete(T request, Throwable failure) {
        if (!request.equals(pending)) return false;
        if (failure == null) {
            reset();
            return true;
        }
        clearPending();
        return false;
    }

    void reset() {
        clearPending();
        attempts = 0;
    }

    private void clearPending() {
        pending = null;
        decoding = false;
        deadline = 0;
    }
}
