package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.network.BookReferenceProjector;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PlayerPublicView;

final class LetterTestViews {
    static final UUID ALICE = UUID.randomUUID();
    static final UUID BOB = UUID.randomUUID();
    private LetterTestViews() {}

    static BookReferenceView reference() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        return BookReferenceProjector.project(1, ContentCatalog.fromRegistries(),
            new RosterConfiguration(new RosterCounts(5, 0, 1, 1), Set.of("chef", "baron", "godfather", "imp")));
    }

    static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge) {
        var apparent = reference.roles().stream().filter(role -> role.id().equals("chef")).findFirst().orElseThrow();
        return game(reference, knowledge, apparent);
    }

    static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.PublicMatchParametersView publicParameters) {
        var apparent = reference.roles().stream().filter(role -> role.id().equals("chef")).findFirst().orElseThrow();
        return game(reference, knowledge, apparent, publicParameters);
    }

    static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.RolePublicView apparent) {
        return game(reference, knowledge, apparent, new net.methanium.veiled.network.view.PublicMatchParametersView());
    }

    private static PlayerGameView game(BookReferenceView reference, List<KnowledgeView> knowledge,
            net.methanium.veiled.network.view.RolePublicView apparent,
            net.methanium.veiled.network.view.PublicMatchParametersView publicParameters) {
        return new PlayerGameView(UUID.randomUUID(), ALICE, MatchPhase.NIGHT_SELECTION, 1, 0L, apparent, List.of(),
            true, false, 0, List.of(), List.of(), knowledge, List.of(),
            List.of(new PlayerPublicView(ALICE, "Alice", true, HandState.DOWN, 0),
                new PlayerPublicView(BOB, "Bob", true, HandState.DOWN, 1)),
            List.of(), reference.baseRoster(), publicParameters, null, null, null, null, null, null, null, null,
            List.of(), List.of(), -1, List.of());
    }
}
