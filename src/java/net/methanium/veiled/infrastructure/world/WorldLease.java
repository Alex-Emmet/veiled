package net.methanium.veiled.infrastructure.world;

import net.minecraft.server.level.ServerLevel;
import java.util.UUID;

public record WorldLease(String id, WorldPurpose purpose, UUID owner, String templateId, ServerLevel level) {}
