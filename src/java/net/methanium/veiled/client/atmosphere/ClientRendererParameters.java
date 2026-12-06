package net.methanium.veiled.client.atmosphere;

import java.util.EnumMap;
import java.util.Map;
import net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture;
import net.minecraft.client.Minecraft;

public final class ClientRendererParameters {
    public record Snapshot(Map<RendererRuntimeSetting, Integer> values) {
        public Snapshot {
            values = Map.copyOf(values);
            values.forEach(RendererRuntimeSetting::validate);
        }

        public int value(RendererRuntimeSetting setting) {
            return values.getOrDefault(setting, setting.defaultValue());
        }

        public Snapshot with(RendererRuntimeSetting setting, int value) {
            var next = new EnumMap<RendererRuntimeSetting, Integer>(RendererRuntimeSetting.class);
            next.putAll(values);
            if (value == setting.defaultValue()) next.remove(setting);
            else next.put(setting, setting.validate(value));
            return new Snapshot(next);
        }
    }

    private static Snapshot current = new Snapshot(Map.of());

    private ClientRendererParameters() {}

    public static Snapshot snapshot() {
        return current;
    }

    static boolean publish(Snapshot next) {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("Renderer preferences require the client thread");
        }
        if (current.equals(next)) return false;

        for (var setting : RendererRuntimeSetting.values()) {
            if (setting.affectsRadiance() && current.value(setting) != next.value(setting)) {
                ClientShaderHistory.invalidate();
                break;
            }
        }
        current = next;
        return true;
    }

    public static float uniform(RendererRuntimeSetting setting) {
        var atmosphere = MinecraftPanoramaCapture.atmosphere();
        var values = atmosphere == null ? current : atmosphere.rendererParameters();
        return setting.encode(values.value(setting));
    }
}
