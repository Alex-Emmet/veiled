package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

public final class ClientLetterPresentationStore {
    private static final ClientLetterPresentationStore INSTANCE = new ClientLetterPresentationStore();
    private UUID matchId;
    private final Map<String, LetterPresentationState> states = new HashMap<>();

    ClientLetterPresentationStore() {}

    public static ClientLetterPresentationStore get() { return INSTANCE; }

    void setMatch(UUID incomingMatch) {
        if (!Objects.equals(matchId, incomingMatch)) {
            matchId = incomingMatch;
            states.clear();
        }
    }

    void reconcile(List<LetterModel> models) {
        var ids = models.stream().map(LetterModel::id).collect(Collectors.toSet());
        states.keySet().retainAll(ids);
        for (var model : models) {
            states.computeIfAbsent(model.id(), ignored -> new LetterPresentationState(switch (model.kind()) {
                case ROLE, ROSTER -> false;
                default -> true;
            })).observe(model);
        }
    }

    LetterPresentationState state(String id) {
        var state = states.get(id);
        if (state == null) throw new IllegalArgumentException("Unknown letter: " + id);
        return state;
    }

    public void clear() {
        matchId = null;
        states.clear();
    }
}
