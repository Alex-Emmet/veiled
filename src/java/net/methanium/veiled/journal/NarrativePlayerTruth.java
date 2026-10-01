package net.methanium.veiled.journal;

import java.util.UUID;

public record NarrativePlayerTruth(UUID player, String actualIdentity, String apparentIdentity) {}
