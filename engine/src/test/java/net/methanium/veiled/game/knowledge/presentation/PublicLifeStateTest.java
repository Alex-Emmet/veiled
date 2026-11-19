package net.methanium.veiled.game.knowledge.presentation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class PublicLifeStateTest {
    @Test
    void hidesNightDeathUntilRevealedAndAllowsLaterRevival() {
        PublicLifeState state = new PublicLifeState();
        UUID player = UUID.randomUUID();

        assertTrue(state.alive(player));

        state.reveal(player, false);
        assertFalse(state.alive(player));

        state.reveal(player, true);
        assertTrue(state.alive(player));
    }
}
