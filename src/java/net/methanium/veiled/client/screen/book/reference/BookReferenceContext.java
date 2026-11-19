package net.methanium.veiled.client.screen.book.reference;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public record BookReferenceContext(Supplier<UUID> matchId, boolean referenceOnly) {
    public BookReferenceContext { Objects.requireNonNull(matchId); }
}
