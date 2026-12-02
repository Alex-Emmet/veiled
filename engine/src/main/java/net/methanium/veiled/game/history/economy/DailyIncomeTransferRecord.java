package net.methanium.veiled.game.history.economy;

import java.util.UUID;

public record DailyIncomeTransferRecord(UUID payer, UUID recipient, int amount, int day) implements net.methanium.veiled.game.history.HistoryFact {}
