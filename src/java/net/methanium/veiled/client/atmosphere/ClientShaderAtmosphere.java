package net.methanium.veiled.client.atmosphere;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.joml.Vector2f;

public final class ClientShaderAtmosphere {
    private static ClientPacketListener connection;
    private static final Vector2f DEFAULT = new Vector2f();
    private static Vector2f uniform = DEFAULT;
    private static float cloudScale;

    private ClientShaderAtmosphere() {}

    public static void register() {
        ClientPayloadDispatch.register(ShaderAtmospherePayload.TYPE, (payload, context) -> {
            var nextUniform = new Vector2f(payload.fogDensity() + 1, payload.cloudDensity() + 1);
            float nextScale = Math.max(payload.cloudScale(), 0);
            boolean changed = !uniform.equals(nextUniform) || Float.compare(cloudScale, nextScale) != 0;

            connection = context.player().connection;
            uniform = nextUniform;
            cloudScale = nextScale;
            if (changed) ClientShaderHistory.invalidate();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (handler == connection) {
                uniform = DEFAULT;
                cloudScale = 0;
                connection = null;
                ClientShaderHistory.invalidate();
            }
        });
    }

    public static float cloudScale() {
        return cloudScale;
    }

    public static Vector2f uniform() {
        // Zero selects the GLSL defaults, including when the shader pack runs without Veiled.
        return uniform;
    }
}
