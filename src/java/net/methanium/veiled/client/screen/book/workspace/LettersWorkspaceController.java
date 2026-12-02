package net.methanium.veiled.client.screen.book.workspace;

import java.util.List;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.reference.PublicReferenceDocument;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;

final class LettersWorkspaceController {
    final ClientLetterPresentationStore presentation;
    final LetterStack letters;
    final EnvelopeDock envelopes;
    List<LetterModel> models = List.of();

    LettersWorkspaceController(ClientLetterPresentationStore presentation) {
        this.presentation = presentation;
        letters = new LetterStack(presentation);
        envelopes = new EnvelopeDock(presentation);
    }

    void reconcile(BookReferenceView view, PlayerGameView game, PublicReferenceDocument document, boolean preview) {
        var result = preview ? null : game != null ? game.result() : ClientGameState.lastResult();
        if (game != null) presentation.setMatch(game.matchId());
        else if (result == null) presentation.setMatch(null);
        var resultReference = game != null ? view : ClientBookReferenceState.viewForMatch(ClientGameState.lastResultMatchId());
        models = !preview && game != null && game == ClientGameState.view() ? ClientLetterInbox.snapshot()
            : LetterModelFactory.build(view, game, result, resultReference,
                document == null ? null : document.content().settings(), document == null ? null : document.key(),
                game == null ? ClientBookReferenceState.documentForMatch(ClientGameState.lastResultMatchId()) : document);
        addLastMatch(preview);
        presentation.reconcile(models);
    }

    void reconcileLetters() {
        models = ClientLetterInbox.snapshot();
        addLastMatch(false);
        presentation.reconcile(models);
    }

    void empty(boolean includeLastMatch) {
        models = List.of();
        if (includeLastMatch) addLastMatch(false);
        presentation.reconcile(models);
    }

    private void addLastMatch(boolean preview) {
        if (preview) return;
        var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.latest();
        if (entry == null) return;
        var next = new java.util.ArrayList<>(models);
        next.add(new LetterModel("last_match:" + entry.header.key().matchId() + ":" + entry.header.revision(), LetterKind.LAST_MATCH,
            List.of(), LetterKind.LAST_MATCH.sealTexture(), Component.translatable("letter.veiled.envelope.last_match"), entry.header.key()));
        models = List.copyOf(next);
    }

    List<LetterModel> openModels() {
        return models.stream().filter(model -> model.kind() != LetterKind.LAST_MATCH && !presentation.state(model.id()).closed).toList();
    }

    List<LetterModel> closedModels() {
        return models.stream().filter(model -> model.kind() == LetterKind.LAST_MATCH || presentation.state(model.id()).closed).toList();
    }

    int capacity(UiRect area, Font font) {
        int inset = LetterStackLayout.TEXT_INSET;
        int minimumHeight = inset * 2 + font.lineHeight;
        return area.height() < minimumHeight || area.width() <= inset * 2 ? 0 : Math.max(0, Math.min(
            1 + area.height() - minimumHeight,
            1 + (area.width() - inset * 2 - 1) / (RoleBookLayout.SCREEN_MARGIN / 2)));
    }

    void layout(UiRect area, Font font, int width, int height, HumanoidArm arm, String preferredId) {
        var openIds = openModels().stream().map(LetterModel::id).toList();
        presentation.reconcileOpenOrder(openIds);
        int allowed = capacity(area, font);
        while (openIds.size() > allowed) {
            String evict = presentation.openOrder().stream().filter(id -> !id.equals(preferredId))
                .findFirst().orElse(openIds.getFirst());
            presentation.state(evict).close();
            openIds = openModels().stream().map(LetterModel::id).toList();
            presentation.reconcileOpenOrder(openIds);
        }
        letters.reconcile(openModels());
        letters.layout(area, font);
        envelopes.reconcile(closedModels(), width, height, arm);
    }
}
