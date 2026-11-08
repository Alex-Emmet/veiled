package net.methanium.veiled.network.view;

import java.util.Objects;

public record PublicReferenceDocument(ReferenceKey key, long revision, PublicReferenceContent content) {
    public PublicReferenceDocument {
        Objects.requireNonNull(key); Objects.requireNonNull(content);
        if (revision < 0) throw new IllegalArgumentException("Negative document revision");
        if (content.settings() != null && !key.matchId().equals(content.settings().matchId()))
            throw new IllegalArgumentException("Settings scope mismatch");
    }
}
