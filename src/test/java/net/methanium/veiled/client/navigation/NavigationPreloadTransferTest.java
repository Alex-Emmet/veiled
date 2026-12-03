package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAccounting;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationSourceLease;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationReadFailurePayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class NavigationPreloadTransferTest {
    @Test void transfersTheFinalPageOfAnArtifactBeyondIntAddressSpace() {
        long page = (long) Integer.MAX_VALUE + 1;
        long offset = page * NavigationTransferData.PRELOAD_PAGE_BYTES;
        String hash = "a".repeat(64);
        var id = UUID.randomUUID();
        var address = NavigationTransferAddress.preload(page).withAttempt(2);
        var request = new NavigationGraphRequestPayload(id, 5, hash, address);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        var accounting = new NavigationAccounting();
        var source = new NavigationSourceLease() {
            @Override public NavigationMetadata metadata() {
                return new NavigationMetadata(4, PagedNavigationFile.FORMAT_VERSION,
                    PagedNavigationFile.movement(PagedNavigationFile.FORMAT_VERSION).id(),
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
            var failure = new NavigationReadFailurePayload(id, 5, hash, address, NavigationAssetException.Kind.INVALID_ARTIFACT);
            NavigationReadFailurePayload.CODEC.encode(buffer, failure);
            assertEquals(failure, NavigationReadFailurePayload.CODEC.decode(buffer));
            var transfer = new NavigationTransferData(source, worker, accounting);
            try (var fragment = transfer.prefetchPreloadPage(page).completion().join()) {
                var payload = new NavigationGraphFragmentPayload(id, 5, hash, address, 29, 0, fragment.fragment(0));
                NavigationGraphFragmentPayload.CODEC.encode(buffer, payload);
                var decoded = NavigationGraphFragmentPayload.CODEC.decode(buffer);
                assertEquals(address, decoded.address());
                assertEquals(29, decoded.bytes().length);
            }
            var blocked = new HashSet<BlockPos>();
            for (int i = 0; i <= NavigationAccessPayload.POSITIONS_PER_PART; i++) blocked.add(new BlockPos(i, 64, -i));
            var access = new NavigationAccessSnapshot(1, true, Set.of(), blocked);
            var parts = transfer.prepareAccess(access, NavigationAccessPayload.POSITIONS_PER_PART).completion().join();
            assertEquals(List.of(NavigationAccessPayload.POSITIONS_PER_PART, 1), parts.stream().map(Set::size).toList());
            assertEquals(blocked, parts.stream().flatMap(Set::stream).collect(java.util.stream.Collectors.toSet()));

            for (int i = 0; i < parts.size(); i++) {
                var payload = new NavigationAccessPayload(id, 5, hash, 2, true, Set.of(), i, parts.size(), parts.get(i));
                buffer.clear();
                NavigationAccessPayload.CODEC.encode(buffer, payload);
                assertTrue(buffer.readableBytes() + 64L <= NavigationAccessPayload.encodedPartBound(parts.get(i).size()));
                assertEquals(payload, NavigationAccessPayload.CODEC.decode(buffer));
            }
            assertThrows(IllegalArgumentException.class, () -> transfer.prefetchPreloadPage(page + 1));
            assertEquals(0, accounting.usage().encodedBytes());
        } finally {
            buffer.release();
        }
    }
}
