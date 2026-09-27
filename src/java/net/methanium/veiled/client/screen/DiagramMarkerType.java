package net.methanium.veiled.client.screen;

import net.minecraft.resources.Identifier;
import net.methanium.veiled.game.presentation.ActionPresentationRegistry;

enum DiagramMarkerType {
    GENERIC("generic_marker.png", true),
    KILL("kill_marker.png", true),
    PROTECT("protected_marker.png", true),
    POISON("poison_marker.png", true),
    CURSE("curse_marker.png", true),
    INVESTIGATE("investigate_marker.png", true),
    GUESS("guess_marker.png", true),
    PICK_MASTER("butler_marker.png", true),
    NOMINATION_CANDIDATE("choose_marker.png", false),
    NOMINATED("nominated_marker.png", false),
    MOONCHILD_CHOICE("moonchild_marker.png", true);

    private final Identifier texture;
    private final boolean fadePreview;

    DiagramMarkerType(String textureName, boolean fadePreview) {
        this.texture = Identifier.fromNamespaceAndPath(
            "veiled", "textures/gui/sprites/ui/" + textureName);
        this.fadePreview = fadePreview;
    }

    Identifier texture() { return texture; }
    boolean fadePreview() { return fadePreview; }

    static DiagramMarkerType fromPresentationId(String presentationId) {
        if (presentationId == null) return GENERIC;
        return switch (presentationId) {
            case ActionPresentationRegistry.KILL -> KILL;
            case ActionPresentationRegistry.PROTECT -> PROTECT;
            case ActionPresentationRegistry.POISON -> POISON;
            case ActionPresentationRegistry.CURSE -> CURSE;
            case ActionPresentationRegistry.INVESTIGATE -> INVESTIGATE;
            case ActionPresentationRegistry.GUESS -> GUESS;
            case ActionPresentationRegistry.PICK_MASTER -> PICK_MASTER;
            case ActionPresentationRegistry.NOMINATION_CANDIDATE -> NOMINATION_CANDIDATE;
            case ActionPresentationRegistry.MOONCHILD_CHOICE -> MOONCHILD_CHOICE;
            default -> GENERIC;
        };
    }
}
