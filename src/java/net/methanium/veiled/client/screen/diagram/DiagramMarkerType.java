package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.minecraft.resources.Identifier;
import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

enum DiagramMarkerType {
    GENERIC("generic_marker.png", true, 100),
    KILL("kill.png", true, 0),
    PROTECT("protected_marker.png", true, 30),
    POISON("poison_marker.png", true, 10),
    CURSE("curse_marker.png", true, 20),
    INVESTIGATE("investigate_marker.png", true, 40),
    GUESS("guess_marker.png", true, 50),
    PICK_MASTER("butler_marker.png", true, 60),
    NOMINATION_CANDIDATE("choose_marker.png", false, 80),
    NOMINATED("nominated_marker.png", false, 0),
    MOONCHILD_CHOICE("moonchild_marker.png", true, 70),
    KLUTZ_CHOICE("klutz.png", true, 70),
    CARTOGRAPHER_FIRST("cartographer_1.png", true, 40),
    CARTOGRAPHER_SECOND("cartographer_2.png", true, 41),
    CARTOGRAPHER_TARGET("cartographer_target.png", true, 42),
    HARBINGER_MARK("harbinger_mark.png", true, 25);

    private final Identifier texture;
    private final boolean fadePreview;
    private final int displayPriority;

    DiagramMarkerType(String textureName, boolean fadePreview, int displayPriority) {
        this.texture = Identifier.fromNamespaceAndPath(
            "veiled", "textures/gui/sprites/ui/selection_markers/" + textureName);
        this.fadePreview = fadePreview;
        this.displayPriority = displayPriority;
    }

    Identifier texture() { return texture; }
    boolean fadePreview() { return fadePreview; }
    int displayPriority() { return displayPriority; }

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
            case ActionPresentationRegistry.KLUTZ_CHOICE -> KLUTZ_CHOICE;
            case "cartographer" -> CARTOGRAPHER_TARGET;
            case "harbinger_mark" -> HARBINGER_MARK;
            default -> GENERIC;
        };
    }
}
