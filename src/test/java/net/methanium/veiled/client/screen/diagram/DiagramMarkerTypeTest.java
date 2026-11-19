package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry;

final class DiagramMarkerTypeTest {
    @Test void markerDescriptionsAndActionStatesAreLocalizedInBothLanguages() throws Exception {
        for (String locale : java.util.List.of("en_us", "de_de")) try (var ignored = new LetterTranslations(locale)) {
            for (var type : DiagramMarkerType.values()) for (var source : DiagramMarkerSource.values()) {
                String text = DiagramMarkerText.description(new DiagramMarker(type, source)).getString();
                assertFalse(text.contains("tooltip.veiled."), text);
            }
            for (var label : net.methanium.veiled.client.screen.inventory.ActionTestAccess.stateLabels())
                assertFalse(label.getString().contains("gui.veiled."));
        }
    }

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
