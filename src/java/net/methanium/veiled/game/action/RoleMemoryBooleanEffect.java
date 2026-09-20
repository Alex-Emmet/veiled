package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.memory.MemoryKey;

public record RoleMemoryBooleanEffect(UUID target, MemoryKey<Boolean> key, boolean value) {}
