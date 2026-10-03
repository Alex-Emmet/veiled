package net.methanium.veiled.world;

public record PreparationTimeouts(long createWorldTicks, long chunkLoadTicks, long acousticTicks, long sessionTicks) {
    public PreparationTimeouts {
        if (createWorldTicks <= 0 || chunkLoadTicks <= 0 || acousticTicks <= 0 || sessionTicks <= 0) {
            throw new IllegalArgumentException("Preparation timeouts must be positive");
        }
    }

    public long forStage(MatchPreparationStage stage) {
        return switch (stage) {
            case CREATING_RUNTIME -> createWorldTicks;
            case LOADING_CHUNKS -> chunkLoadTicks;
            case LOADING_ACOUSTICS, SCANNING_ACOUSTICS, BUILDING_ROOMS, VALIDATING_ACOUSTICS -> acousticTicks;
            case PREPARING_SESSION -> sessionTicks;
            default -> Long.MAX_VALUE;
        };
    }
}
