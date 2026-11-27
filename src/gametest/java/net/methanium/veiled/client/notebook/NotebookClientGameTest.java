package net.methanium.veiled.client.notebook;

import static net.methanium.veiled.network.payload.documents.DocumentViewPayload.Failure.NONE;
import static net.methanium.veiled.network.payload.documents.DocumentViewPayload.Failure.SLOT_OCCUPIED;

import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.TestServerProperties;
import net.methanium.veiled.client.screen.notebook.NotebookScreen;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.documents.DocumentViewPayload;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.participant.PrivateVoteView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

@SuppressWarnings("UnstableApiUsage")
public final class NotebookClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().createServer(TestServerProperties.ephemeralPort()); var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null && ClientBookReferenceState.view() != null);
            context.runOnClient(client -> {
                var match = UUID.randomUUID();
                var reference = ClientBookReferenceState.view();
                var meeting = new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(), 0, 0);
                var nomination = new NominationView(false, 0, TargetSpec.none(), List.of());
                var role = reference.roles().getFirst();
                ClientGameState.update(new PlayerGameView(match, client.player.getUUID(), MatchPhase.FREE_DAY,
                    1, 100, role, List.of(), true, false, 1,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), reference.baseRoster(), null,
                    nomination, new TableLayoutView(1, 0), meeting, PrivateVoteView.inactive(), null));
                var inventory = client.player.getInventory();
                var previous = inventory.getItem(0);
                inventory.setItem(0, ItemStack.EMPTY);
                try {
                    savedPageRejectsStaleAndDuplicateReplies(client, match);
                    dirtyPageSavesNewerTextBeforeTearing(client, match);
                } finally {
                    client.gui.setScreen(null);
                    inventory.setItem(0, previous);
                    ClientNotebookSession.clear();
                    ClientGameState.clear();
                }
            });
        }
    }

    private static void savedPageRejectsStaleAndDuplicateReplies(Minecraft client, UUID match) {
        var page = open(client, match, 1, "Saved text");
        var draft = draft(client);
        var olderRead = nextRequest(() -> ClientNotebookSession.read(page, 0));
        var declined = nextRequest(() -> ClientNotebookSession.tear(draft));
        ClientNotebookSession.receive(client, new DocumentViewPayload(match, declined, page.notebookId(), page.pageId(),
            0, 0, "", false, false, new UUID(0, 0), SLOT_OCCUPIED));
        require(draft.failed && draft.page.attached() && !ClientNotebookSession.tearing(draft.page), "Rejected tear changed the page");

        var tear = nextRequest(() -> ClientNotebookSession.tear(draft));
        var detached = reply(page, tear, page.pageId(), 0, 2, "", false);
        ClientNotebookSession.receive(client, detached);
        ClientNotebookSession.receive(client, reply(page, olderRead, page.pageId(), 0, 1, page.text(), true));
        ClientNotebookSession.receive(client, detached);
        require(draft.page.equals(detached) && draft.text.isEmpty(), "A late reply reattached the page");

        var away = nextRequest(() -> ClientNotebookSession.read(draft.page, 1));
        ClientNotebookSession.receive(client, reply(page, away, UUID.randomUUID(), 1, 0, "Other page", true));
        require(draft(client).page.page() == 1, "Navigation did not show the next page");
        var back = nextRequest(() -> ClientNotebookSession.read(draft(client).page, 0));
        ClientNotebookSession.receive(client, reply(page, back, new UUID(0, 0), 0, 0, "", false));
        require(draft(client).page.page() == 0 && !draft(client).page.attached(), "Navigation restored the torn page");
    }

    private static void dirtyPageSavesNewerTextBeforeTearing(Minecraft client, UUID match) {
        var page = open(client, match, 0, "");
        var draft = draft(client);
        draft.text = "First edit";
        var first = nextRequest(() -> ClientNotebookSession.tear(draft));
        draft.text = "Second edit";
        var second = nextRequest(() -> ClientNotebookSession.receive(client,
            reply(page, first, page.pageId(), 0, 1, "First edit", true)));
        require(draft.dirty() && draft.text.equals("Second edit"), "First save overwrote a newer edit");

        var tear = nextRequest(() -> ClientNotebookSession.receive(client,
            reply(page, second, page.pageId(), 0, 2, "Second edit", true)));
        require(!draft.dirty() && ClientNotebookSession.tearing(draft.page), "Tear did not follow the second save");
        ClientNotebookSession.receive(client, reply(page, tear, page.pageId(), 0, 3, "", false));
        require(!draft.page.attached() && !ClientNotebookSession.pending(draft.page), "Dirty page did not tear after saving");
    }

    private static DocumentViewPayload open(Minecraft client, UUID match, long revision, String text) {
        var request = UUID.randomUUID();
        var page = new DocumentViewPayload(match, request, UUID.randomUUID(), UUID.randomUUID(), 0, revision,
            text, true, true, new UUID(0, 0), NONE);
        ClientNotebookSession.opening(request, page.notebookId(), client.gui.screen());
        ClientNotebookSession.receive(client, page);
        return page;
    }

    private static DocumentViewPayload reply(DocumentViewPayload original, UUID request, UUID pageId,
            int page, long revision, String text, boolean attached) {
        return new DocumentViewPayload(original.matchId(), request, original.notebookId(), pageId, page, revision,
            text, attached, true, attached ? new UUID(0, 0) : UUID.randomUUID(), NONE);
    }

    private static ClientNotebookSession.Draft draft(Minecraft client) {
        if (!(client.gui.screen() instanceof NotebookScreen screen)) throw new AssertionError("Notebook is closed");
        try {
            var lookup = MethodHandles.privateLookupIn(NotebookScreen.class, MethodHandles.lookup());
            return (ClientNotebookSession.Draft) lookup.findVarHandle(NotebookScreen.class, "draft", ClientNotebookSession.Draft.class).get(screen);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static UUID nextRequest(Runnable action) {
        var pending = pending();
        var before = Set.copyOf(pending.keySet());
        action.run();
        var newRequests = pending.keySet().stream().filter(id -> !before.contains(id)).toList();
        require(newRequests.size() == 1, "Expected exactly one new notebook request");
        return (UUID) newRequests.getFirst();
    }

    private static Map<?, ?> pending() {
        try {
            var lookup = MethodHandles.privateLookupIn(ClientNotebookSession.class, MethodHandles.lookup());
            return (Map<?, ?>) lookup.findStaticVarHandle(ClientNotebookSession.class, "pending", Map.class).get();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
