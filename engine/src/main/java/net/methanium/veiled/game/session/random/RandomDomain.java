package net.methanium.veiled.game.session.random;

public enum RandomDomain {
    ROSTER("roster"),
    PUBLIC_ROSTER_SETUP("public_roster_setup"),
    SETUP_INFORMATION("setup_information"),
    ABSENT_ROLE_ALLOCATION("absent_role_allocation"),
    NIGHT_RESOLUTION("night_resolution"),
    ROLE_TRIGGER("role_trigger"),
    PRESENTATION_DELAY("presentation_delay"),
    ECONOMY("economy"),
    FORENSICS("forensics"),
    DEVICE_FREQUENCY("device_frequency");

    private final String seedName;
    RandomDomain(String seedName) { this.seedName = seedName; }

    /** Stable named sub-seeds do not depend on enum order or draws in another stream. */
    public long seed(long masterSeed) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(java.nio.ByteBuffer.allocate(Long.BYTES).putLong(masterSeed).array());
            digest.update(seedName.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.nio.ByteBuffer.wrap(digest.digest()).getLong();
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
