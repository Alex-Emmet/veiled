package net.methanium.veiled.game.history;

import java.util.Objects;
import java.util.UUID;

public record ActionExecutionId(UUID value) {
    public ActionExecutionId { Objects.requireNonNull(value); }
    public static ActionExecutionId create() { return new ActionExecutionId(UUID.randomUUID()); }
}
