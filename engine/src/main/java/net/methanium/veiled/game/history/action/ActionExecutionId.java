package net.methanium.veiled.game.history.action;

import java.util.Objects;
import java.util.UUID;

public record ActionExecutionId(UUID value) implements net.methanium.veiled.game.history.HistoryFact {
    public ActionExecutionId { Objects.requireNonNull(value); }
    public static ActionExecutionId create() { return new ActionExecutionId(UUID.randomUUID()); }
}
