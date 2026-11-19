package net.methanium.veiled.client.cartography;

import java.util.function.BooleanSupplier;
import net.methanium.veiled.client.cartography.ClientCartographyState.CartographyState;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.network.codec.cartography.CartographyFragmentAssembler;

final class ClientCartographyTransfer {
    private CartographyDefinition book;
    private CartographyState state = CartographyState.UNAVAILABLE;
    private CartographyFragmentAssembler transfer;
    private CartographyFragmentAssembler decoding;
    private int retries;
    private long retryAt;

    CartographyDefinition book() { return book; }
    CartographyState state() { return state; }

    void start(Runnable request) {
        state = CartographyState.LOADING;
        retries = 0;
        request.run();
    }

    void requested(String hash, int length, int fragments) {
        transfer = new CartographyFragmentAssembler(hash, length, fragments);
        retryAt = System.nanoTime() + 20_000_000_000L;
        retries++;
    }

    void tick(Runnable request) {
        if (state != CartographyState.LOADING || decoding != null || System.nanoTime() < retryAt) return;
        if (retries < 3) request.run();
        else { state = CartographyState.FAILED; transfer = null; }
    }

    void fragment(int index, byte[] bytes, BooleanSupplier current) {
        if (state != CartographyState.LOADING || transfer == null) return;
        try {
            if (!transfer.accept(index, bytes)) return;
            var completed = transfer;
            transfer = null;
            decoding = completed;
            ClientCartographyNetworking.decodeCompleted(completed, (decoded, failure) -> {
                if (decoding != completed || !current.getAsBoolean()) return;
                decoding = null;
                if (failure != null) { retryAt = 0; return; }
                book = decoded;
                state = CartographyState.READY;
            });
        } catch (RuntimeException failure) { transfer = null; retryAt = 0; }
    }

    void clear() {
        book = null;
        transfer = null;
        decoding = null;
        state = CartographyState.UNAVAILABLE;
    }
}
