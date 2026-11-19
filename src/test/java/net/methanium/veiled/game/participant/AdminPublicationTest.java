package net.methanium.veiled.game.participant;

import net.methanium.veiled.game.session.contract.*;

import net.methanium.veiled.game.session.contract.MatchViews;
import net.methanium.veiled.game.session.contract.ViewInvalidation;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminPublicationTest {
    @Test void bindingsAndViewsRetryWithoutRepeatingTheMutation() {
        var player = UUID.randomUUID();
        int[] mutations = { 0 }, bindings = { 0 }, publications = { 0 };
        var views = new ViewInvalidation(new MatchViews() {
            public void publish(UUID id) { publishAll(); }
            public void sessionEnded(UUID id) {}
            public void refreshActionBindings(Set<UUID> players) {
                if (++bindings[0] == 1) throw new IllegalStateException("binding transport failed");
            }
            public void publishAll() {
                if (++publications[0] == 1) throw new IllegalStateException("view transport failed");
            }
        });
        assertDoesNotThrow(() -> views.mutate(() -> {
            mutations[0]++;
            views.refreshActionBindings(Set.of(player));
            views.publishAll();
        }));
        assertEquals(0, publications[0]);
        views.retryPendingPublications();
        assertEquals(2, bindings[0]);
        assertEquals(1, publications[0]);
        views.retryPendingPublications();
        views.retryPendingPublications();
        assertEquals(1, mutations[0]);
        assertEquals(2, bindings[0]);
        assertEquals(2, publications[0]);
    }
}
