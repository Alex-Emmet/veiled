package net.methanium.veiled.presentation.journal.model;

import java.util.UUID;

public record NarrativePlayerTruth(UUID player, String actualIdentity, String apparentIdentity) {}
