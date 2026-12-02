package net.methanium.veiled.client.editor.navigation;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

sealed interface PathEditorHit {
    sealed interface Endpoint extends PathEditorHit {
        UUID id();
    }

    record Point(UUID id) implements Endpoint {}
    record Destination(UUID id) implements Endpoint {}
    record Approach(UUID destinationId, UUID pointId, boolean explicit) implements PathEditorHit {
        Approach(UUID destinationId, UUID pointId) { this(destinationId, pointId, true); }
    }
    record Link(UUID id) implements PathEditorHit {}
    record Terrain(Vec3 feet, boolean supported) implements PathEditorHit {}
    record Miss() implements PathEditorHit {}
}
