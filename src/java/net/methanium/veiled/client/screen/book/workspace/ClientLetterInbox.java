package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import java.util.*;
import net.methanium.veiled.client.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

public final class ClientLetterInbox {
    private record Scope(ClientRoomSession.Token connection, UUID epoch, UUID match, UUID viewer) {}
    private static Scope scope;
    private static final LetterInboxLedger<String, Object> ledger = new LetterInboxLedger<>();
    private static PlayerGameView latest;
    private static boolean historyInstalled;
    private static List<LetterModel> models = List.of();
    private static final Map<LetterModel, Long> versions = new IdentityHashMap<>();
    private static Map<String, LetterInboxLedger.Input<Object>> semantic = Map.of();

    private ClientLetterInbox() {}

    private static Scope authorizedScope(PlayerGameView game) {
        var room = ClientRoomState.view();
        if (room != null && (room.surface() != PlayerSurface.ACTIVE_PARTICIPANT || !Objects.equals(room.matchId(), game.matchId()))) return null;
        return new Scope(ClientRoomSession.token(), room == null ? null : room.roomEpoch(), game.matchId(), game.selfId());
    }
    public static boolean acceptGame(PlayerGameView game) {
        return accept(game, false);
    }

    public static boolean acceptHistory(PlayerGameView game) {
        return accept(game, true);
    }

    private static boolean accept(PlayerGameView game, boolean historyUpdated) {
        var incoming = authorizedScope(game);
        if (incoming == null) { clear(); return true; }
        boolean baseline = !incoming.equals(scope);
        if (baseline) { clear(); scope = incoming; ClientLetterPresentationStore.get().setMatch(game.matchId()); }
        var next = LetterSemanticProjector.capture(game);
        boolean historyBaseline = historyUpdated && !historyInstalled;
        if (historyUpdated) historyInstalled = true;
        var changes = baseline ? ledger.installBaseline(next)
            : historyBaseline ? ledger.supplementBaseline(next) : ledger.applyLive(next);
        boolean presentationChanged = baseline || historyBaseline || !changes.changed().isEmpty() || !changes.removed().isEmpty()
            || latest == null || !latest.players().equals(game.players());
        latest = game;
        semantic = next;
        if (presentationChanged) rebuild();
        return presentationChanged;
    }
    public static boolean authorizationChanged() {
        var game = ClientGameState.view();
        var authorized = game == null ? null : authorizedScope(game);
        if (Objects.equals(scope, authorized)) return false;
        if (authorized == null) { clear(); return true; }
        // The first game snapshot can precede the room's active-participant authorization.
        return acceptGame(game);
    }
    public static void referencesChanged() { if (latest != null) rebuild(); }
    private static void rebuild() {
        long started = net.methanium.veiled.client.diagnostics.ClientDiagnostics.start();
        try {
        var document = ClientBookReferenceState.documentForMatch(latest.matchId());
        if (document == null) { models = List.of(); versions.clear(); return; }
        var previous = new HashMap<String, LetterModel>();
        for (var model : models) previous.put(model.id(), model);
        var prepared = LetterModelFactory.build(document.content().book(), latest, latest.result(), document.content().book(),
            document.content().settings(), document.key(), document);
        models = prepared.stream().map(model -> {
            var old = previous.get(model.id());
            var state = ledger.state(model.id());
            return old != null && old.equals(model) && (state == null || Objects.equals(versions.get(old), state.revision())) ? old : model;
        }).toList();
        versions.clear();
        for (var model : models) {
            var state = ledger.state(model.id());
            if (state != null) versions.put(model, state.revision());
        }
        // The panel owns removals after replacing its models, including its synthetic last-match letter.
        ClientLetterPresentationStore.get().reconcile(models, false);
        mirrorUnread();
        } finally {
            net.methanium.veiled.client.diagnostics.ClientDiagnostics.finish(net.methanium.veiled.debug.client.DiagnosticStage.UI_MODEL_UPDATE, started, models.size());
        }
    }
    static List<LetterModel> snapshot() { return models; }
    static boolean owns(String id) { return semantic.containsKey(id); }
    static void markRead(LetterModel model) {
        var version = versions.get(model);
        if (version == null) return;
        if (!Objects.equals(scope, latest == null ? null : authorizedScope(latest))) return;
        net.methanium.veiled.client.onboarding.ClientOnboarding.letterVisible(model.kind());
        ledger.markRead(model.id(), version);
        mirrorUnread();
    }

    static void renderedTerm(LetterModel model, String term) {
        if (!versions.containsKey(model) || !Objects.equals(scope, latest == null ? null : authorizedScope(latest))) return;
        if ((model.kind() == net.methanium.veiled.client.screen.letters.model.LetterKind.INITIAL_INFORMATION
                || model.kind() == net.methanium.veiled.client.screen.letters.model.LetterKind.ROLE_INFORMATION)
                && (term.equals("neighbour") || term.equals("alive_neighbour")))
            net.methanium.veiled.client.onboarding.OnboardingExposure.neighborInformationVisible();
    }
    private static void mirrorUnread() {
        var presentation = ClientLetterPresentationStore.get();
        for (var model : models) {
            var state = ledger.state(model.id());
            if (state != null) presentation.state(model.id()).unread = state.unread();
        }
    }
    public static void flushNotifications(Minecraft client) {
        authorizationChanged();
        if (scope == null) return;
        var readable = new HashMap<String, Long>();
        versions.forEach((model, revision) -> { if (!model.paragraphs().isEmpty()) readable.put(model.id(), revision); });
        if (!ledger.drainReady(readable).isEmpty()) client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
    }
    public static void clear() {
        scope = null; latest = null; historyInstalled = false; models = List.of(); semantic = Map.of(); versions.clear(); ledger.clear();
        ClientLetterPresentationStore.get().clear();
    }
}
