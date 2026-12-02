package net.methanium.veiled.game.mechanics.meeting.nomination;

import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class NominationSession {
    private final long nominationId;
    private final UUID nominator;
    private final UUID nominee;
    private final List<BoardPlacementEffect> placementEffects = new ArrayList<>();
    private int additionalRequiredYes;

    public NominationSession(long nominationId, UUID nominator, UUID nominee) {
        this.nominationId = nominationId;
        this.nominator = nominator;
        this.nominee = nominee;
    }

    public long nominationId() { return nominationId; }
    public UUID nominator() { return nominator; }
    public UUID nominee() { return nominee; }
    public int additionalRequiredYes() { return additionalRequiredYes; }
    public void requireAdditionalYes(int amount) { additionalRequiredYes = amount; }
    public void addPlacementEffect(BoardPlacementEffect effect) { placementEffects.add(effect); }
    public List<BoardPlacementEffect> placementEffects() { return List.copyOf(placementEffects); }
}
