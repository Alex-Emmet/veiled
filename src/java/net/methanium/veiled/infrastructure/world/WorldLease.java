package net.methanium.veiled.infrastructure.world;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;

public record WorldLease(String id, WorldPurpose purpose, UUID owner, String templateId, ServerLevel level,
        WorldLifecycleOwnership ownership) {
    public WorldLease {
        Objects.requireNonNull(id);
        Objects.requireNonNull(purpose);
        Objects.requireNonNull(templateId);
        Objects.requireNonNull(level);
        Objects.requireNonNull(ownership);
        if (ownership == WorldLifecycleOwnership.SERVER_PRIMARY) {
            Objects.requireNonNull(owner);
            if (purpose != WorldPurpose.LOBBY) throw new IllegalArgumentException("Primary binding must be a lobby");
        }
    }

    public WorldLease(String id, WorldPurpose purpose, UUID owner, String templateId, ServerLevel level) {
        this(id, purpose, owner, templateId, level, WorldLifecycleOwnership.DISPOSABLE_RUNTIME);
    }
}
