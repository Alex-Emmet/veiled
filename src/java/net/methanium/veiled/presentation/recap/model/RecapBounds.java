package net.methanium.veiled.presentation.recap.model;

public record RecapBounds(long outcomeEvaluatedAfterFactId, long historyThroughFactId) {
    public RecapBounds {
        if (outcomeEvaluatedAfterFactId < 0 || historyThroughFactId < outcomeEvaluatedAfterFactId)
            throw new IllegalArgumentException("Invalid recap fact boundaries");
    }
}
