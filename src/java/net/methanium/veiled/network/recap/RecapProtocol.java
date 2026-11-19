package net.methanium.veiled.network.recap;

import net.methanium.veiled.presentation.recap.model.RecapLimits;

public final class RecapProtocol {
    // Schema 2 and transport v2 require a coordinated client/server update.
    public static final int SCHEMA_VERSION = 2;
    public static final RecapLimits LIMITS = new RecapLimits(512, 24 * 1024, 12 * 1024 * 1024,
        50_000, 50_000, 12);
    public static final int MAX_STRING_BYTES = 16 * 1024;
    public static final int MAX_PLAYERS = 256;

    private RecapProtocol() {}

    static void revision(long revision) {
        if (revision < 0) throw new IllegalArgumentException("Invalid recap revision");
    }

    static void hash(String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid recap hash");
    }
}
