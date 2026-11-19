package net.methanium.veiled.game.session.ending;

public record MatchEndPresentation(String contentIdentity, int entryCount, boolean complete) {
    public static final int MAX_ENTRIES = 32;
    public MatchEndPresentation {
        if (contentIdentity == null || contentIdentity.isBlank() || contentIdentity.length() > 128
                || entryCount < 0 || entryCount > MAX_ENTRIES)
            throw new IllegalArgumentException("Invalid result acceptance receipt");
    }
}
