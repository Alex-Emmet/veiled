package net.methanium.veiled.game.history;

import java.util.UUID;

public record TerminalCancellationRecord(String kind, UUID commitmentId, UUID actor,
        UUID abilityInstanceId, String abilityId, int selectedRound, int dueRound) {}
