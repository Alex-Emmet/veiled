package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.presentation.ActionPresentationRegistry;

final class DiagramMarkerTypeTest {
    @Test
    void nominationCandidatePreviewDoesNotFade() {
        assertFalse(DiagramMarkerType.fromPresentationId(
            ActionPresentationRegistry.NOMINATION_CANDIDATE).fadePreview());
    }

    @Test
    void moonchildUsesTheSameMarkerTypeForItsPresentation() {
        assertSame(DiagramMarkerType.MOONCHILD_CHOICE,
            DiagramMarkerType.fromPresentationId(ActionPresentationRegistry.MOONCHILD_CHOICE));
    }
}
