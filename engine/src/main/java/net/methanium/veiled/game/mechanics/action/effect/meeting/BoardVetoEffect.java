package net.methanium.veiled.game.mechanics.action.effect.meeting;

import java.util.UUID;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

public record BoardVetoEffect(UUID councillor, UUID target, long nominationId,
        HistoricalIdentity sourceIdentity, HistoricalIdentity targetIdentity) {}
