package net.methanium.veiled.game.development;

import java.util.UUID;

import net.methanium.veiled.game.memory.MemoryKey;

public final class DevelopmentMemoryKeys {
    private DevelopmentMemoryKeys() {}

    public static final MemoryKey<UUID> VOTE_TARGET = new MemoryKey<>("vote_target", UUID.class);
}
