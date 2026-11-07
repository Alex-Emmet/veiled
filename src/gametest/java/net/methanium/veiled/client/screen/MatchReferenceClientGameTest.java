package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientVictoryOpening;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.network.payload.documents.BookReferencePayload;
import net.methanium.veiled.network.view.*;

@SuppressWarnings("UnstableApiUsage")
public final class MatchReferenceClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientBookReferenceState.viewForMatch(null) != null);
            context.runOnClient(client -> {
                var waiting = ClientBookReferenceState.viewForMatch(null);
                UUID matchId = UUID.randomUUID();
                var role = waiting.roles().stream().filter(candidate -> candidate.id().equals("chef")).findFirst().orElseThrow();
                var result = new GameResultView("GOOD", "test", "screen.veiled.result.title",
                    List.of(new FinalPlayerView(client.player.getUUID(), "ReferenceProbe", "chef", "chef", true)), List.of(), List.of());
                var game = new PlayerGameView(matchId, client.player.getUUID(), MatchPhase.GAME_END, 1, 0,
                    role, List.of(), true, false, 0, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    waiting.baseRoster(), null, null, null, null, null, result);
                ClientGameState.update(game);
                var unavailable = new BookAndLetterScreen(client.player);
                client.gui.setScreen(unavailable);
                if (!models(unavailable).isEmpty()) throw new AssertionError("Live match used a waiting book reference");

                var active = new BookReferenceView(waiting.revision() + 1, waiting.baseRoster(), waiting.availableRoleIds(),
                    waiting.guaranteedRoleIds(), waiting.publicRoleRules(), waiting.roles());
                String effectiveTiming = "120s (2400 ticks)";
                var settings = new PublicMatchSettingsView(matchId, List.of(new PublicMatchSettingsView.Entry("freeDayTicks", effectiveTiming)));
                ClientBookReferenceState.update(new BookReferencePayload(matchId, active, settings));
                var book = new BookAndLetterScreen(client.player);
                client.gui.setScreen(book);
                var roster = models(book).stream().filter(model -> model.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
                if (roster.paragraphs().stream().flatMap(paragraph -> paragraph.spans().stream())
                        .noneMatch(span -> span.text().getString().contains(effectiveTiming)))
                    throw new AssertionError("Roster letter omitted the effective match settings");
                if (ClientBookReferenceState.viewForMatch(UUID.randomUUID()) != null)
                    throw new AssertionError("Reference accepted an unrelated match ID");

                ClientGameState.clearLiveSession();
                var returned = new BookReferenceView(active.revision() + 1, waiting.baseRoster(), waiting.availableRoleIds(),
                    waiting.guaranteedRoleIds(), waiting.publicRoleRules(), waiting.roles());
                ClientBookReferenceState.update(new BookReferencePayload(BookReferencePayload.WAITING, returned, null));
                if (ClientBookReferenceState.viewForMatch(matchId) != active)
                    throw new AssertionError("Returning to waiting discarded the historical reference");
                ClientVictoryOpening.request(matchId, client);
                if (!(client.gui.screen() instanceof BookAndLetterScreen victory)) throw new AssertionError("Victory book did not open");
                if (!models(victory).stream().map(LetterModel::kind).toList().equals(List.of(LetterKind.ROSTER, LetterKind.SUMMARY)))
                    throw new AssertionError("Victory book lost the summary or retained private live-match letters");
                client.gui.setScreen(null);
            });
        }
    }

    @SuppressWarnings("unchecked")
    private static List<LetterModel> models(BookAndLetterScreen screen) {
        try {
            var field = BookAndLetterScreen.class.getDeclaredField("letterModels");
            field.setAccessible(true);
            return (List<LetterModel>) field.get(screen);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
}
