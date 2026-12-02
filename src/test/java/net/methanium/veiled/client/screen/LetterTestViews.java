package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.network.projection.reference.BookReferenceProjector;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;

public final class LetterTestViews {
    public static final UUID ALICE = UUID.randomUUID();
    public static final UUID BOB = UUID.randomUUID();
    private LetterTestViews() {}

    public static BookReferenceView reference() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        return BookReferenceProjector.project(1, ContentCatalog.fromRegistries(),
            new RosterConfiguration(new RosterCounts(5, 0, 1, 1), Set.of("chef", "baron", "godfather", "imp")));
    }

    public static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge) {
        var apparent = reference.roles().stream().filter(role -> role.id().equals("chef")).findFirst().orElseThrow();
        return game(reference, knowledge, apparent);
    }

    public static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView publicParameters) {
        var apparent = reference.roles().stream().filter(role -> role.id().equals("chef")).findFirst().orElseThrow();
        return game(reference, knowledge, apparent, publicParameters);
    }

    public static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.gameplay.publicview.RolePublicView apparent) {
        return game(reference, knowledge, apparent, new net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView());
    }

    private static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.gameplay.publicview.RolePublicView apparent,
            net.methanium.veiled.network.view.gameplay.publicview.PublicMatchParametersView publicParameters) {
        return new PlayerGameView(UUID.randomUUID(), ALICE, MatchPhase.NIGHT_SELECTION, 1, 0L, apparent, List.of(),
            true, false, 0, List.of(), List.of(), knowledge, List.of(),
            List.of(new PlayerPublicView(ALICE, "Alice", true, HandState.DOWN, 0),
                new PlayerPublicView(BOB, "Bob", true, HandState.DOWN, 1)),
            List.of(), reference.baseRoster(), publicParameters, null, null, null, null, null, null, null, null,
            List.of(), List.of(), -1, List.of());
    }
}
