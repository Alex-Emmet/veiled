package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class NavigationPreloadTransferTest {
    @Test void transfersTheFinalPageOfAnArtifactBeyondIntAddressSpace() {
        long page = (long) Integer.MAX_VALUE + 1;
        long offset = page * NavigationTransferData.PRELOAD_PAGE_BYTES;
        String hash = "a".repeat(64);
        var id = UUID.randomUUID();
        var address = NavigationTransferAddress.preload(page);
        var request = new NavigationGraphRequestPayload(id, 5, hash, address);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        var accounting = new NavigationAccounting();
        var source = new NavigationSourceLease() {
            @Override public NavigationMetadata metadata() {
                return new NavigationMetadata(4, PagedNavigationFile.FORMAT_VERSION, NavigationGraph.STANDARD_PLAYER,
                    hash, offset + 29, List.of());
            }

            @Override public NavigationValidationReceipt validationReceipt() { throw new UnsupportedOperationException(); }
            @Override public NavigationSourceLease retain() { return this; }
            @Override public void close() {}

            @Override public byte[] read(long start, int length) {
                assertEquals(offset, start);
                assertEquals(29, length);
                return new byte[length];
            }
        };

        try (var worker = new WorldIoExecutor()) {
            NavigationGraphRequestPayload.CODEC.encode(buffer, request);
            assertEquals(request, NavigationGraphRequestPayload.CODEC.decode(buffer));
            var transfer = new NavigationTransferData(source, worker, accounting);
            try (var fragment = transfer.prefetchPreloadPage(page).completion().join()) {
                var payload = new NavigationGraphFragmentPayload(id, 5, hash, address, 29, 0, fragment.fragment(0));
                NavigationGraphFragmentPayload.CODEC.encode(buffer, payload);
                var decoded = NavigationGraphFragmentPayload.CODEC.decode(buffer);
                assertEquals(address, decoded.address());
                assertEquals(29, decoded.bytes().length);
            }
            assertThrows(IllegalArgumentException.class, () -> transfer.prefetchPreloadPage(page + 1));
            assertEquals(0, accounting.usage().encodedBytes());
        } finally {
            buffer.release();
        }
    }
}
