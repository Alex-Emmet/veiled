package net.methanium.veiled.game.history;

import net.methanium.veiled.game.information.Observation;

public record ObservationLedgerRecord(long sequence, Observation observation) {}
