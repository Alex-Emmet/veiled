package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextContext;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.methanium.veiled.presentation.recap.model.*;
import java.util.List;
import java.util.UUID;

final class KnowledgeTextFormatterTest {
    @Test
    void archivedContextUsesRecapPlayersAndFixedRoles() {
        var id = UUID.randomUUID();
        var player = new RecapPlayer(id, "Archived name", 0, "knight", "knight", Team.GOOD, true, PersonalResult.WIN);
        var recap = new MatchRecap(UUID.randomUUID(), 1, new RecapBounds(0, 0), Team.GOOD, false,
            List.of(player), new VictoryStory(RecapMessage.of("victory"), List.of(), List.of()), List.of());
        var role = new RolePublicView("knight", "archived.role.name", "", "", "", "GOOD", "VILLAGER", 0, 0, 0);
        var book = new BookReferenceView(1, null, List.of(), List.of(), List.of(), List.of(role));
        var context = new KnowledgeTextContext(recap, book);
        var playerEntry = new KnowledgeView(null, InformationSubject.none(), InformationValue.player(id), "unknown", 0, MatchPhase.NIGHT_SELECTION);
        var roleEntry = new KnowledgeView(null, InformationSubject.none(), InformationValue.role("knight"), "unknown", 0, MatchPhase.NIGHT_SELECTION);

        assertEquals("Archived name", KnowledgeTextFormatter.format(context, playerEntry).getString());
        assertEquals(net.methanium.veiled.client.presentation.VeiledRoleText.roleName(role), KnowledgeTextFormatter.format(context, roleEntry));
        assertEquals(net.minecraft.network.chat.Component.translatable("knowledge.veiled.timing.night", 1), KnowledgeTextFormatter.timing(playerEntry));
    }

    @Test
    void phasesMapToKnowledgeTimingKinds() {
        assertEquals(KnowledgeTextFormatter.TimingKind.STARTING, KnowledgeTextFormatter.timingKind(MatchPhase.STARTING));
        assertEquals(KnowledgeTextFormatter.TimingKind.MORNING, KnowledgeTextFormatter.timingKind(MatchPhase.MORNING));
        assertEquals(KnowledgeTextFormatter.TimingKind.DAY, KnowledgeTextFormatter.timingKind(MatchPhase.FREE_DAY));
        assertEquals(KnowledgeTextFormatter.TimingKind.MEETING, KnowledgeTextFormatter.timingKind(MatchPhase.MEETING));
        assertEquals(KnowledgeTextFormatter.TimingKind.RETURN_HOME, KnowledgeTextFormatter.timingKind(MatchPhase.RETURN_HOME));
        assertEquals(KnowledgeTextFormatter.TimingKind.NIGHT, KnowledgeTextFormatter.timingKind(MatchPhase.NIGHT_SELECTION));
        assertEquals(KnowledgeTextFormatter.TimingKind.NIGHT, KnowledgeTextFormatter.timingKind(MatchPhase.NIGHT_RESOLUTION));
        assertEquals(KnowledgeTextFormatter.TimingKind.GAME_END, KnowledgeTextFormatter.timingKind(MatchPhase.GAME_END));
    }
}
