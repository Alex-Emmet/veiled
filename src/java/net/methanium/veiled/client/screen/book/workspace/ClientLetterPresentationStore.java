package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

public final class ClientLetterPresentationStore {
    record BookPosition(RoleBookSection chapter, String roleId, int roleListPage, int detailPage) {}

    private static final ClientLetterPresentationStore INSTANCE = new ClientLetterPresentationStore();
    private UUID matchId;
    private final Map<String, LetterPresentationState> states = new HashMap<>();
    private final List<String> openOrder = new ArrayList<>();
    BookPosition bookPosition;
    final BookLayoutCache layouts = new BookLayoutCache();
    int firstEnvelope;

    ClientLetterPresentationStore() {}

    public static ClientLetterPresentationStore get() { return INSTANCE; }

    void setMatch(UUID incomingMatch) {
        if (!Objects.equals(matchId, incomingMatch)) {
            matchId = incomingMatch;
            states.clear();
            openOrder.clear();
            firstEnvelope = 0;
            layouts.clear();
        }
    }

    List<String> reconcile(List<LetterModel> models) {
        return reconcile(models, true);
    }

    List<String> reconcile(List<LetterModel> models, boolean removeMissing) {
        if (removeMissing) layouts.retainLetters(models);
        var ids = models.stream().map(LetterModel::id).collect(Collectors.toSet());
        if (removeMissing) states.keySet().retainAll(ids);
        openOrder.removeIf(id -> (removeMissing && !ids.contains(id)) || states.get(id).closed);
        for (var model : models) {
            if (model.kind() == LetterKind.LAST_MATCH) continue;
            var state = states.get(model.id());
            if (state != null && !state.closed && !openOrder.contains(model.id())) openOrder.add(model.id());
        }
        var newlyAdded = new ArrayList<String>();
        for (var model : models) {
            boolean rules = model.kind() == LetterKind.RULES || model.kind() == LetterKind.RESULT_RULES || model.kind() == LetterKind.LAST_MATCH;
            var state = states.get(model.id());
            if (state == null) {
                state = new LetterPresentationState(rules);
                states.put(model.id(), state);
                if (!state.closed) {
                    newlyAdded.add(model.id());
                    openOrder.add(model.id());
                }
            }
            if (this != INSTANCE || !ClientLetterInbox.owns(model.id())) state.observe(model);
            if (model.kind() == LetterKind.LAST_MATCH) {
                var recap = net.methanium.veiled.client.recap.ClientMatchRecapStore.get(model.recapKey());
                state.unread = recap != null && recap.automaticPresentation != null && recap.automaticPresentation.pending();
            } else if (rules || this == INSTANCE && model.kind() == LetterKind.ROSTER) state.markRead();
        }
        return List.copyOf(newlyAdded);
    }

    List<String> openOrder() { return List.copyOf(openOrder); }

    void markRead(LetterModel model) {
        if (this == INSTANCE && ClientLetterInbox.owns(model.id())) ClientLetterInbox.markRead(model);
        else state(model.id()).markRead();
    }

    List<String> reconcileOpenOrder(List<String> openIds) {
        var valid = new java.util.HashSet<>(openIds);
        openOrder.removeIf(id -> !valid.contains(id));
        for (String id : openIds) {
            if (!openOrder.contains(id)) openOrder.add(id);
        }
        return List.copyOf(openOrder);
    }

    void bringOpenToFront(String id) {
        if (openOrder.remove(id)) openOrder.add(id);
    }

    LetterPresentationState state(String id) {
        var state = states.get(id);
        if (state == null) throw new IllegalArgumentException("Unknown letter: " + id);
        return state;
    }

    public void clear() {
        layouts.clear();
        matchId = null;
        states.clear();
        openOrder.clear();
        bookPosition = null;
        firstEnvelope = 0;
    }
}
