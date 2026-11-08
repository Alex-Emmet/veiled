package net.methanium.veiled.game.history;

import java.util.UUID;

public record DailyIncomeTransferRecord(UUID payer, UUID recipient, int amount, int day) {}
