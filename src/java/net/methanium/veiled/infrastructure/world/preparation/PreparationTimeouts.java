package net.methanium.veiled.infrastructure.world.preparation;

public record PreparationTimeouts(long createWorldMillis, long chunkLoadMillis, long acousticMillis, long sessionMillis,
        ActivePhaseClientStallPolicy activePhaseClientStallPolicy) {
    public enum ActivePhaseClientStallPolicy { MANUAL, DISCONNECT }

    public PreparationTimeouts(long createWorldMillis, long chunkLoadMillis, long acousticMillis, long sessionMillis) {
        this(createWorldMillis, chunkLoadMillis, acousticMillis, sessionMillis, ActivePhaseClientStallPolicy.MANUAL);
    }

    public PreparationTimeouts {
        java.util.Objects.requireNonNull(activePhaseClientStallPolicy);
        if (createWorldMillis <= 0 || chunkLoadMillis <= 0 || acousticMillis <= 0 || sessionMillis <= 0) {
            throw new IllegalArgumentException("Preparation timeouts must be positive");
        }
    }

    public java.util.OptionalLong stallMillis(MatchPreparationStage stage) {
        return switch (stage) {
            case CREATING_RUNTIME -> java.util.OptionalLong.of(createWorldMillis);
            case LOADING_CHUNKS -> java.util.OptionalLong.of(chunkLoadMillis);
            case INITIALIZING_PARTICIPANTS, WAITING_FOR_CLIENTS, REMOVING_ROOM_BORDERS, VALIDATING_PORTALS, HANDING_OFF_VOICE ->
                java.util.OptionalLong.of(sessionMillis);
            default -> java.util.OptionalLong.empty();
        };
    }
}
