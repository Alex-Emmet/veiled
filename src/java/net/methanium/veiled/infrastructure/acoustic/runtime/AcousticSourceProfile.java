package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.UUID;

public record AcousticSourceProfile(UUID source, AcousticListeningProfile profile) {}
