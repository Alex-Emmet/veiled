package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.minecraft.resources.Identifier;
import net.methanium.veiled.Veiled;

record DiagramMarker(DiagramMarkerType type, DiagramMarkerSource source, String abilityId) {
    DiagramMarker(DiagramMarkerType type, DiagramMarkerSource source) {
        this(type, source, null);
    }

    boolean preview() { return source == DiagramMarkerSource.HOVER_PREVIEW; }

    Identifier texture() {
        if (abilityId == null || type == DiagramMarkerType.CARTOGRAPHER_FIRST
                || type == DiagramMarkerType.CARTOGRAPHER_SECOND || type == DiagramMarkerType.CARTOGRAPHER_TARGET) {
            return type.texture();
        }
        return Veiled.id("textures/gui/sprites/ui/selection_markers/" + abilityId + ".png");
    }
}
