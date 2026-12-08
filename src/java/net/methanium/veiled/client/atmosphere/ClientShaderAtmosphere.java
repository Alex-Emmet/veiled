package net.methanium.veiled.client.atmosphere;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.methanium.veiled.network.atmosphere.ShaderAtmospherePayload;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.joml.Vector2f;

public final class ClientShaderAtmosphere {
    public record Snapshot(float fog, float cloud, float scale) {}
    private static ClientPacketListener connection;
    private static final Vector2f DEFAULT = new Vector2f();
    private static Vector2f uniform = DEFAULT;
    private static float cloudScale;
    private static long observationGeneration;

    private ClientShaderAtmosphere() {}

    public static void register() {
        ClientPayloadDispatch.register(ShaderAtmospherePayload.TYPE, (payload, context) -> {
            var nextUniform = new Vector2f(payload.fogDensity() + 1, payload.cloudDensity() + 1);
            float nextScale = Math.max(payload.cloudScale(), 0);
            boolean changed = !uniform.equals(nextUniform) || Float.compare(cloudScale, nextScale) != 0;

            if (changed || connection != context.player().connection) observationGeneration++;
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
                observationGeneration++;
                ClientShaderHistory.invalidate();
            }
        });
    }

    public static float cloudScale() {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        return atmosphere == null ? cloudScale : atmosphere.serverParameters().scale();
    }

    public static Snapshot snapshot() {
        return new Snapshot(uniform.x(), uniform.y(), cloudScale);
    }

    public static long observationGeneration() {
        return observationGeneration;
    }

    public static Vector2f uniform() {
        // Zero selects the GLSL defaults, including when the shader pack runs without Veiled.
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        if (atmosphere == null) return uniform;

        var frozen = atmosphere.serverParameters();
        return new Vector2f(frozen.fog(), frozen.cloud());
    }
}
