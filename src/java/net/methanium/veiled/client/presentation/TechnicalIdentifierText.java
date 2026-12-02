package net.methanium.veiled.client.presentation;

import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.release.MapContentProfile;

public final class TechnicalIdentifierText {
    public record Value(String compact, String full) {
        public Value {
            Objects.requireNonNull(compact);
            Objects.requireNonNull(full);
        }
    }

    private TechnicalIdentifierText() {}

    public static Value compact(String full, int maxCharacters) {
        Objects.requireNonNull(full);
        if (maxCharacters < 3) throw new IllegalArgumentException("Budget too small");
        int length = full.codePointCount(0, full.length());
        if (length <= maxCharacters) return new Value(full, full);
        int prefixLength = maxCharacters / 2;
        int suffixLength = maxCharacters - prefixLength - 1;
        int prefixEnd = full.offsetByCodePoints(0, prefixLength);
        int suffixStart = full.offsetByCodePoints(full.length(), -suffixLength);
        return new Value(full.substring(0, prefixEnd) + "…"
            + full.substring(suffixStart), full);
    }

    public static Value contentDigest(String fingerprint, int maxCharacters) {
        Objects.requireNonNull(fingerprint);
        if (!fingerprint.startsWith(MapContentProfile.PREFIX))
            return compact(fingerprint, maxCharacters);
        String digest = fingerprint.substring(MapContentProfile.PREFIX.length());
        return new Value(compact(digest, maxCharacters).compact(), fingerprint);
    }
}
