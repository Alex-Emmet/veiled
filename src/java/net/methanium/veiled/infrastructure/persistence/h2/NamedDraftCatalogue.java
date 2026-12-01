package net.methanium.veiled.infrastructure.persistence.h2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;

final class NamedDraftCatalogue {
    private final Map<String, NamedMapDrafts.OpenedDraft> entries = new HashMap<>();
    private final List<CompletableFuture<Void>> releases = new ArrayList<>();

    synchronized void put(NamedMapDrafts.OpenedDraft draft) {
        var before = entries.put(draft.definition().id(), draft);
        if (before != null) retire(before);
    }

    synchronized MapDefinition get(String id) {
        var draft = entries.get(id);
        return draft == null ? null : draft.definition();
    }

    synchronized NamedMapDrafts.OpenedDraft retainCurrent(String id) {
        var current = entries.get(id);
        return current == null ? null : new NamedMapDrafts.OpenedDraft(current.definition(), current.cartography().retain());
    }

    synchronized Collection<MapDefinition> values() {
        return entries.values().stream().map(NamedMapDrafts.OpenedDraft::definition).toList();
    }

    synchronized CartographyReadLease retain(MapDefinition draft) {
        var current = entries.get(draft.id());
        if (current != null && current.definition().cartography() == draft.cartography()) {
            return current.cartography().retain();
        }
        return CartographyReadLease.retainDocument(draft.cartography());
    }

    synchronized void adopt(MapDefinition draft, CartographyReadLease owner) {
        var current = entries.get(draft.id());
        if (current != null && draft.revision() < current.definition().revision()) return;

        CartographyReadLease next;
        if (owner != null) next = owner.retain(draft.cartography());
        else if (current != null) next = current.cartography().retain(draft.cartography());
        else next = CartographyReadLease.retainDocument(draft.cartography());
        put(new NamedMapDrafts.OpenedDraft(draft, next));
    }

    synchronized void retire(String id) {
        var existing = entries.get(id);
        if (existing != null) {
            var definition = existing.definition().withCartography(null);
            put(new NamedMapDrafts.OpenedDraft(definition, CartographyReadLease.resident(null)));
        }
    }

    synchronized CompletableFuture<Void> retireAll() {
        entries.values().forEach(this::retire);
        entries.clear();
        return CompletableFuture.allOf(releases.toArray(CompletableFuture[]::new));
    }

    private void retire(NamedMapDrafts.OpenedDraft draft) {
        releases.removeIf(receipt -> receipt.isDone() && !receipt.isCompletedExceptionally());
        var receipt = draft.cartography().retire();
        if (!receipt.isDone() || receipt.isCompletedExceptionally()) releases.add(receipt);
    }
}
