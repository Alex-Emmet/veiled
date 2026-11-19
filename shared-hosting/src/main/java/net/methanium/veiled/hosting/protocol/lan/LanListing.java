package net.methanium.veiled.hosting.protocol.lan;

import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.session.Compatibility;

public record LanListing(LanRoute route, long revision, String hostName, Optional<String> mapName,
        Compatibility compatibility, JoinReadiness readiness, LanPopulation population,
        LanArrivalHint arrivalHint, boolean acceptingNewConnections) {
    public static final int NAME_BYTES = 128;
    public LanListing {
        Objects.requireNonNull(route); Objects.requireNonNull(mapName); Objects.requireNonNull(compatibility);
        Objects.requireNonNull(readiness); Objects.requireNonNull(population); Objects.requireNonNull(arrivalHint);
        if (revision < 0) throw new IllegalArgumentException("Negative revision");
        validateName(hostName); mapName.ifPresent(LanListing::validateName);
        if (route instanceof LanRoute.Managed && mapName.isEmpty()) throw new IllegalArgumentException("Managed map required");
    }
    private static void validateName(String value) {
        if (value == null || value.isBlank() || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > NAME_BYTES || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid listing name");
    }
    public LanKey key() { return route.key(); }
    public boolean available() { return acceptingNewConnections && readiness.readyFor(JoinRoute.DIRECT_LAN) && population.freeGuestSlots() > 0; }
}
