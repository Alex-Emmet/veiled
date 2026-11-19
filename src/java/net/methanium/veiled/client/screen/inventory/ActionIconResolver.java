package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import java.util.Optional;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

final class ActionIconResolver {
    private static final String SPRITE_PREFIX = "ui/actions/";
    private static final String RESOURCE_PREFIX = "textures/gui/sprites/ui/actions/";

    private ActionIconResolver() {}

    static Optional<Identifier> resolve(Minecraft minecraft, String presentationId) {
        if (presentationId == null || presentationId.isBlank()) return Optional.empty();
        Identifier resource = Identifier.fromNamespaceAndPath("veiled", RESOURCE_PREFIX + presentationId + ".png");
        if (minecraft.getResourceManager().getResource(resource).isEmpty()) return Optional.empty();
        return Optional.of(Identifier.fromNamespaceAndPath("veiled", SPRITE_PREFIX + presentationId));
    }
}
