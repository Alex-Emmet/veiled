package net.methanium.veiled.onboarding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.util.UUID;
import net.methanium.veiled.client.onboarding.ClientOnboarding;
import net.methanium.veiled.client.session.ClientRoomSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class OnboardingRuntimeOwnershipTest {
    @AfterEach void clear() { ClientOnboarding.clear(); }

    @Test
    void allocatingForTheAcceptedConnectionKeepsParticipantScope() throws ReflectiveOperationException {
        var token = new ClientRoomSession.Token(1L);
        var runtime = runtime(token);
        var match = UUID.randomUUID();
        var viewer = UUID.randomUUID();
        var room = UUID.randomUUID();
        var participant = field(runtime, "participant").get(runtime);
        field(participant, "connection").set(participant, token);
        field(participant, "match").set(participant, match);
        field(participant, "viewer").set(participant, viewer);
        field(participant, "roomEpoch").set(participant, room);

        assertSame(runtime, runtime(token));
        assertEquals(match, field(participant, "match").get(participant));
        assertEquals(viewer, field(participant, "viewer").get(participant));
        assertEquals(room, field(participant, "roomEpoch").get(participant));
    }

    @Test
    void replacementConnectionCannotRetainOldMatchOrPresentation() throws ReflectiveOperationException {
        var before = runtime(new ClientRoomSession.Token(1L));
        var participant = field(before, "participant").get(before);
        field(participant, "match").set(participant, UUID.randomUUID());
        field(before, "active").set(before, "book.open");

        var after = runtime(new ClientRoomSession.Token(2L));

        var replacement = field(after, "participant").get(after);
        assertNull(field(replacement, "match").get(replacement));
        assertNull(field(after, "active").get(after));
        assertNull(field(before, "active").get(before));
    }

    private static Object runtime(ClientRoomSession.Token token) throws ReflectiveOperationException {
        var method = ClientOnboarding.class.getDeclaredMethod("runtimeFor", ClientRoomSession.Token.class);
        method.setAccessible(true);
        return method.invoke(null, token);
    }

    private static Field field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
