package net.methanium.veiled.journal;

import java.util.UUID;

public record NarrativeRegistration(UUID subject, String actualIdentity, String registeredIdentity) {}
