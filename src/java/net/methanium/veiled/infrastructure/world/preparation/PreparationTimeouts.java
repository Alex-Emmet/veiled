package net.methanium.veiled.infrastructure.world.preparation;

public record PreparationTimeouts(long createWorldMillis, long chunkLoadMillis, long acousticMillis, long sessionMillis) {
    public PreparationTimeouts {
        if (createWorldMillis <= 0 || chunkLoadMillis <= 0 || acousticMillis <= 0 || sessionMillis <= 0) {
            throw new IllegalArgumentException("Preparation timeouts must be positive");
        }
    }

    public long forStage(MatchPreparationStage stage) {
        return switch (stage) {
            case CREATING_RUNTIME -> createWorldMillis;
            case LOADING_CHUNKS -> chunkLoadMillis;
            case LOADING_ACOUSTICS, SCANNING_ACOUSTICS, BUILDING_ROOMS, VALIDATING_ACOUSTICS -> acousticMillis;
            case PREPARING_SESSION, INITIALIZING_PARTICIPANTS, WAITING_FOR_CLIENTS, REMOVING_ROOM_BORDERS, VALIDATING_PORTALS, HANDING_OFF_VOICE -> sessionMillis;
            default -> Long.MAX_VALUE;
        };
    }
}
