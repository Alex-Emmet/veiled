package net.methanium.veiled.client.editor.navigation;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;

sealed interface PathEditorHit {
    record Point(UUID id) implements PathEditorHit {}
    record Link(UUID id) implements PathEditorHit {}
    record Terrain(Vec3 feet, boolean supported) implements PathEditorHit {}
    record Miss() implements PathEditorHit {}
}
