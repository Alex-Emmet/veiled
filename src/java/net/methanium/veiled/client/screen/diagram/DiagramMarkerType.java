package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

enum DiagramMarkerType {
    GENERIC(100),
    KILL(0),
    PROTECT(30),
    POISON(10),
    CURSE(20),
    INVESTIGATE(40),
    GUESS(50),
    PICK_MASTER(60),
    NOMINATION_CANDIDATE(80),
    NOMINATED(0),
    MOONCHILD_CHOICE(70),
    KLUTZ_CHOICE(70),
    CARTOGRAPHER_TARGET(42),
    HARBINGER_MARK(25);

    private final int displayPriority;

    DiagramMarkerType(int displayPriority) { this.displayPriority = displayPriority; }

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
