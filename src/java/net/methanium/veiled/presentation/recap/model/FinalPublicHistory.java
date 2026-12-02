package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;

public record FinalPublicHistory(List<PublicActionView> actions, List<PublicDeclaration> declarations,
        List<PublicDeathAnnouncement> deathAnnouncements) {
    public static final FinalPublicHistory EMPTY = new FinalPublicHistory(List.of(), List.of(), List.of());

    public FinalPublicHistory {
        actions = List.copyOf(actions);
        declarations = List.copyOf(declarations);
        deathAnnouncements = List.copyOf(deathAnnouncements);
    }
}
