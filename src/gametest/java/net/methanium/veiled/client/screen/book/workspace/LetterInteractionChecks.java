package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import static net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest.*;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

final class LetterInteractionChecks {
    private LetterInteractionChecks() {}

    static void run() {
        var client = Minecraft.getInstance();
        var reference = ClientBookReferenceState.view();
        var chef = reference.roles().stream().filter(role -> role.id().equals("chef")).findFirst().orElseThrow();
        var knowledge = List.of(
            new KnowledgeView(ObservationType.COUNT_RESULT, InformationSubject.none(), InformationValue.integer(7), "chef_info", 0, MatchPhase.STARTING),
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.roles(List.of("monk")), "instigator_safe_claims", 0, MatchPhase.STARTING));
        var view = new PlayerGameView(UUID.randomUUID(), client.player.getUUID(), MatchPhase.NIGHT_SELECTION, 1, 0,
            chef, List.of(), true, false, 0, List.of(), List.of(), knowledge, List.of(), List.of(), List.of(),
            reference.baseRoster(), null, null, null, null, null, null);
        ReferenceProtocolFixture.receive(view.matchId(), reference, null, null);
        ClientGameState.update(view);
        var screen = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
        client.gui.setScreen(screen);
        screen.resize(854, 480);
        var store = ClientLetterPresentationStore.get();
        var initial = model(screen, LetterKind.INITIAL_INFORMATION);
        var claims = model(screen, LetterKind.SAFE_CLAIMS);
        invoke(screen, "closeLetter", new Class<?>[] { String.class }, new Object[] { initial.id() });
        invoke(screen, "closeLetter", new Class<?>[] { String.class }, new Object[] { claims.id() });
        if (!store.state(initial.id()).closed) throw new AssertionError("Closing initial information did not seal it");
        openFromDock(screen, initial.id());
        if (store.state(initial.id()).closed) throw new AssertionError("Opening initial information left it closed");
        if (!text(initial).contains("7")) throw new AssertionError("Initial reading missing");
        openFromDock(screen, claims.id());
        if (!claims.sealTexture().equals(net.minecraft.resources.Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/seals/instigator_safe_claims.png")) || store.state(claims.id()).closed)
            throw new AssertionError("Safe claims did not open with its own seal");
        if (text(model(screen, LetterKind.ROLE)).contains("7") || text(model(screen, LetterKind.ROLE)).contains("Monk")) {
            throw new AssertionError("Knowledge was duplicated in Identity");
        }
        var letters = (LetterStack) field(screen, "letters");
        letters.bringToFront(initial.id());
        invoke(screen, "refreshLetterLayout", new Class<?>[] { String.class }, new Object[] { null });
        var order = letters.selectionOrder();
        screen.onClose();
        screen = new BookAndLetterScreen<>(client.player.containerMenu, client.player);
        client.gui.setScreen(screen);
        if (!order.equals(((LetterStack) field(screen, "letters")).selectionOrder())) throw new AssertionError("Paper ordering changed on reopen");
        checkCapacity(screen, claims.id(), initial.id());
        checkFallback(screen, claims.id());
        checkPinnedScrolling(screen);
        ClientGameState.clear();
        ReferenceProtocolFixture.receive(net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING, reference, null, view.matchId());
        client.gui.setScreen(new BookAndLetterScreen<>(client.player.containerMenu, client.player));
        @SuppressWarnings("unchecked")
        var publicModels = (List<LetterModel>) field(client.gui.screen(), "letterModels");
        if (publicModels.stream().anyMatch(model -> model.kind() == LetterKind.SAFE_CLAIMS || model.kind() == LetterKind.TEAM_DOSSIER)) {
            throw new AssertionError("Unprojected private letters appeared");
        }
        client.gui.screen().onClose();
    }

    private static void checkPinnedScrolling(BookAndLetterScreen screen) {
        screen.resize(854, 360);
        var models = java.util.stream.IntStream.range(0, 30)
            .mapToObj(index -> new LetterModel("dock_" + index, LetterKind.INITIAL_INFORMATION, List.of())).toList();
        ClientLetterPresentationStore.get().reconcile(models);
        for (var model : models) ClientLetterPresentationStore.get().state(model.id()).close();
        setField(screen, "letterModels", models);
        invoke(screen, "refreshLetterLayout", new Class<?>[] { String.class }, new Object[] { null });
        var dock = (EnvelopeDock) field(screen, "envelopes");
        var layout = (EnvelopeDockLayout.Layout) field(dock, "layout");
        if (layout.placements().size() < 3) throw new AssertionError("Pin test needs three visible envelopes");
        middleClickEnvelope(screen, "dock_0");
        middleClickEnvelope(screen, "dock_1");
        var rest = layout.placements().get(2).restingBounds();
        int x = rest.left() + 4;
        int y = rest.top() + 4;
        dock.updateHover(x, y);
        if (!ClientLetterPresentationStore.get().state("dock_0").pinned
                || !ClientLetterPresentationStore.get().state("dock_1").pinned
                || !"dock_2".equals(field(dock, "hoveredId"))) throw new AssertionError("Pins and exclusive hover interfered");
        screen.mouseScrolled(x, y, 0, -1);
        if (!dock.scrollBlocked() || !field(dock, "firstVisible").equals(0)) throw new AssertionError("Scrolling hid a pinned envelope");
        middleClickEnvelope(screen, "dock_0");
        screen.mouseScrolled(x, y, 0, -1);
        if (!field(dock, "firstVisible").equals(1)) throw new AssertionError("Unpinning did not release viewport");
    }

    private static void middleClickEnvelope(BookAndLetterScreen screen, String id) {
        var dock = (EnvelopeDock) field(screen, "envelopes");
        var layout = (EnvelopeDockLayout.Layout) field(dock, "layout");
        var rest = layout.placements().stream().filter(placed -> placed.model().id().equals(id)).findFirst().orElseThrow().restingBounds();
        for (int y = rest.top() - EnvelopeDockLayout.RAISE; y < layout.clip().bottom(); y++) {
            for (int x = rest.left(); x < rest.right(); x++) {
                if (!id.equals(dock.clickableAt(x, y))) continue;
                screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x, y,
                    new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE, 0)), false);
                return;
            }
        }
        throw new AssertionError("Pinned envelope has no exposed hit region");
    }

    private static void checkCapacity(BookAndLetterScreen screen, String claimsId, String initialId) {
        var layout = (RoleBookLayout.Layout) field(screen, "bookLayout");
        int inset = LetterStackLayout.TEXT_INSET;
        var client = Minecraft.getInstance();
        setField(screen, "bookLayout", new RoleBookLayout.Layout(layout.book(), layout.leftPage(), layout.rightPage(),
            layout.leftBody(), layout.rightBody(), new UiRect(0, 0, inset * 2 + 5, inset * 2 + client.font.lineHeight + 1)));
        invoke(screen, "refreshLetterLayout", new Class<?>[] { String.class }, new Object[] { initialId });
        var store = ClientLetterPresentationStore.get();
        var order = ((LetterStack) field(screen, "letters")).selectionOrder();
        if (!order.equals(List.of(claimsId, initialId))) throw new AssertionError("Capacity did not evict oldest papers first: " + order);
        if (!store.state("roster").closed) throw new AssertionError("Evicted roster has no envelope");
    }

    private static void checkFallback(BookAndLetterScreen screen, String id) {
        var client = Minecraft.getInstance();
        // Exercise an actual compact dock and the selector's return callback.
        screen.resize(40, 180);
        var dock = (EnvelopeDock) field(screen, "envelopes");
        if (!dock.needsCompactAccess()) throw new AssertionError("No compact access on narrow layout");
        var button = (Button) field(screen, "compactAccess");
        if (!button.visible) throw new AssertionError("Compact Letters control is hidden");
        screen.mouseClicked(click(button.getX() + 1, button.getY() + 1), false);
        if (!(client.gui.screen() instanceof ClosedLetterSelectorScreen)) throw new AssertionError("Letters control did not open selector");
        var selector = client.gui.screen();
        var title = model(screen, LetterKind.SAFE_CLAIMS).title().getString();
        var selection = selector.children().stream().filter(widget -> widget instanceof Button entry
            && entry.getMessage().getString().equals(title))
            .map(widget -> (Button) widget).findFirst().orElseThrow();
        selector.mouseClicked(click(selection.getX() + 1, selection.getY() + 1), false);
        // Returning to the parent restores its actual window size. Force the no-paper geometry for the reader path.
        var layout = (RoleBookLayout.Layout) field(screen, "bookLayout");
        setField(screen, "bookLayout", new RoleBookLayout.Layout(layout.book(), layout.leftPage(), layout.rightPage(),
            layout.leftBody(), layout.rightBody(), new UiRect(0, 0, 1, 1)));
        var state = ClientLetterPresentationStore.get().state(id);
        state.close();
        boolean unread = state.unread;
        invoke(screen, "refreshLetterLayout", new Class<?>[] { String.class }, new Object[] { null });
        invoke(screen, "openEnvelope", new Class<?>[] { String.class }, new Object[] { id });
        if (!(client.gui.screen() instanceof LetterReaderScreen) || !state.closed || state.unread != unread) {
            throw new AssertionError("Opening a reader changed placement or read state before extraction");
        }
        var reader = client.gui.screen();
        var text = (LetterTextLayout.Layout) field(reader, "text");
        var span = text.spans().stream().filter(value -> value.action() instanceof LetterAction.OpenRole).findFirst().orElseThrow();
        state.scrollLine = 0;
        if (ClientBookReferenceState.role("monk").isEmpty()) throw new AssertionError("Monk reference missing from reader");
        reader.mouseClicked(click(4 + span.x() + 1, 26 + span.line() * client.font.lineHeight + 1), false);
        if (!(client.gui.screen() instanceof RoleInfoScreen)) throw new AssertionError("Reader role link did not navigate: "
            + span + ", reader=" + reader.width + "x" + reader.height + ", current=" + client.gui.screen());
        client.gui.screen().onClose();
        reader.onClose();
    }

    private static void openFromDock(BookAndLetterScreen screen, String id) {
        var dock = (EnvelopeDock) field(screen, "envelopes");
        var layout = (EnvelopeDockLayout.Layout) field(dock, "layout");
        var placed = layout.placements().stream().filter(value -> value.model().id().equals(id)).findFirst().orElseThrow();
        var bounds = placed.restingBounds();
        for (int x = bounds.left(); x < bounds.right(); x++) {
            int y = bounds.top() + 8;
            if (!id.equals(dock.clickableAt(x, y))) continue;
            screen.mouseClicked(click(x, y), false);
            return;
        }
        throw new AssertionError("Envelope has no exposed click target: " + id);
    }

    @SuppressWarnings("unchecked")
    private static LetterModel model(BookAndLetterScreen screen, LetterKind kind) {
        return ((List<LetterModel>) field(screen, "letterModels")).stream().filter(model -> model.kind() == kind).findFirst().orElseThrow();
    }

    private static String text(LetterModel model) {
        return model.paragraphs().stream().flatMap(paragraph -> paragraph.spans().stream())
            .map(span -> span.text().getString()).collect(java.util.stream.Collectors.joining());
    }
}
