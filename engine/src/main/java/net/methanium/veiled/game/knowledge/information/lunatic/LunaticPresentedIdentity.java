package net.methanium.veiled.game.knowledge.information.lunatic;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

public record LunaticPresentedIdentity(LunaticEpisode recipient, UUID actionObserver, UUID subject) {
    public record Assigned(LunaticPresentedIdentity link, HistoricalIdentity subjectAtAssignment) implements HistoryFact {}

    public LunaticPresentedIdentity {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(actionObserver);
        Objects.requireNonNull(subject);
        if (recipient.playerId().equals(subject) || actionObserver.equals(subject)) {
            throw new IllegalArgumentException("Presented subject must differ from the recipient and observer");
        }
    }
}
