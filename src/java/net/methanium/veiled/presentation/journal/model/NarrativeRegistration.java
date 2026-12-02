package net.methanium.veiled.presentation.journal.model;

import java.util.UUID;

public record NarrativeRegistration(UUID subject, String actualIdentity, String registeredIdentity) {}
