package net.methanium.veiled.game.history.action;

import java.util.UUID;

public record TerminalCancellationRecord(String kind, UUID commitmentId, UUID actor,
        UUID abilityInstanceId, String abilityId, int selectedRound, int dueRound) implements net.methanium.veiled.game.history.HistoryFact {}
