package net.methanium.veiled.client;

import net.methanium.veiled.client.session.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import net.methanium.veiled.network.payload.match.MatchClientLifecycle;
import net.methanium.veiled.network.payload.match.MatchLifecyclePayload;
import org.junit.jupiter.api.Test;

class ClientMatchLifecycleStateTest {
    @Test
    void staleGameEndSnapshotCannotReplaceWaiting() {
        ClientMatchLifecycleState.clear();
        UUID matchId = UUID.randomUUID();
        assertTrue(ClientMatchLifecycleState.update(new MatchLifecyclePayload(null, 2,
            MatchClientLifecycle.WAITING)));
        assertFalse(ClientMatchLifecycleState.update(new MatchLifecyclePayload(matchId, 1,
            MatchClientLifecycle.GAME_END)));
        assertFalse(ClientMatchLifecycleState.returningToLobby());
    }
}
