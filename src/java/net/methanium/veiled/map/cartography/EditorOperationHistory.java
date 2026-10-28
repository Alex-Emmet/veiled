package net.methanium.veiled.map.cartography;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Session-scoped outcomes. Recovering an unknown ID also prevents its later execution. */
public final class EditorOperationHistory {
    public record Outcome(boolean accepted, long revision) {}
    private final Map<UUID, Outcome> outcomes = new HashMap<>();

    public Outcome get(UUID id) { return outcomes.get(id); }
    public Outcome complete(UUID id, boolean accepted, long revision) {
        return outcomes.computeIfAbsent(id, ignored -> new Outcome(accepted, revision));
    }
    public Outcome recover(UUID id, long revision) { return complete(id, false, revision); }
}
