package net.methanium.veiled.server;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;

class ServerNextTickQueueTest {
    @Test
    void newQueueIsEmpty() {
        assertEquals(0, new ServerNextTickQueue().size());
    }

    @Test
    void serverRuntimeDoesNotOwnStaticNextTickQueue() {
        for (var field : ServerRuntime.class.getDeclaredFields()) {
            assertFalse(Modifier.isStatic(field.getModifiers()) && field.getType() == ServerNextTickQueue.class,
                () -> "Static next-tick queue retains callbacks after server shutdown: " + field.getName());
        }
    }
}
