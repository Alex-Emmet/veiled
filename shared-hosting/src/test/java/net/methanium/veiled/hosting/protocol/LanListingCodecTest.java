package net.methanium.veiled.hosting.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.lan.*;
import org.junit.jupiter.api.Test;

final class LanListingCodecTest {
    @Test void fallbackListingKeepsItsOwnArrivalHintAndRejectsOldEnvelope() throws IOException {
        var listing = new LanListing(new LanRoute.Dedicated(UUID.randomUUID()), 1, "Server", Optional.empty(),
            HostingProtocol.compatibility("26.3"), new JoinReadiness(true, true, true, true, true, false, false),
            new LanPopulation(0, 5, 5), LanArrivalHint.SERVER_WAITING, true);

        byte[] bytes = LanListingCodec.listing(LanListingCodec.ANNOUNCE, listing, 25565, 25566, null);
        assertEquals(listing, LanListingCodec.decode(bytes).listing());
        bytes[5] = 1;
        assertThrows(IOException.class, () -> LanListingCodec.decode(bytes));
    }
}
