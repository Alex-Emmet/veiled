package net.methanium.veiled.client.voice;

import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.methanium.veiled.Veiled;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;

/** Opt-in client diagnostics. No server room information is read or exposed. */
public final class VoiceAcousticDebug {
    private VoiceAcousticDebug() {}

    public static void register(VoiceRenderCoordinator coordinator, VoiceOpenAlAdapter adapter) {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("voice_acoustics"), (graphics, delta) -> {
            var font = Minecraft.getInstance().font;
            int y = 8;
            graphics.text(font, String.format(Locale.ROOT, "Voice capture %.2f ms, callback %.3f ms, cache %d hits / %d misses",
                coordinator.captureNanos() / 1.0e6, adapter.callbackNanos() / 1.0e6,
                coordinator.cacheHits(), coordinator.cacheMisses()), 8, y, 0xFFFFFFFF, true);
            y += 12;
            for (var entry : coordinator.diagnostics().entrySet()) {
                var d = entry.getValue();
                String path = d.path() == null ? d.status().toString() : (d.path().direct() ? "direct" : "indirect")
                    + String.format(Locale.ROOT, " %.2f m at %s", d.path().pathLength(), d.path().apparentSource());
                graphics.text(font, entry.getKey() + " " + path, 8, y, 0xFFFFFFFF, true);
                y += 12;
                graphics.text(font, String.format(Locale.ROOT, "rev %d, nodes %d, %.2f ms, align %.2f / %.2f, %s",
                    d.revision(), d.expandedNodes(), d.solveNanos() / 1.0e6, d.speakerAlignment(), d.listenerAlignment(), d.cache()),
                    8, y, 0xFFFFFFFF, true);
                y += 12;
            }
            for (var entry : adapter.diagnostics().entrySet()) {
                var d = entry.getValue();
                graphics.text(font, String.format(Locale.ROOT, "channel %s speaker %s perceptual %.3f gain %.3f",
                    entry.getKey(), d.speaker(), d.perceptualGain(), d.finalGain()), 8, y, 0xFFFFFFFF, true);
                y += 12;
            }
        });
        // Particles make the verified path and arrival marker visible without changing world blocks.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null || client.level.getGameTime() % 5 != 0) return;
            for (var d : coordinator.diagnostics().values()) {
                if (d.path() == null) continue;
                var path = d.path();
                for (int i = 1; i < path.points().size(); i++) {
                    var a = path.points().get(i - 1);
                    var b = path.points().get(i);
                    int steps = Math.min(128, (int) Math.ceil(a.distanceTo(b) * 4));
                    for (int n = 0; n < steps; n++) {
                        var p = a.lerp(b, (double) n / steps);
                        client.level.addParticle(ParticleTypes.END_ROD, p.x, p.y, p.z, 0, 0, 0);
                    }
                }
                var p = path.apparentSource();
                client.level.addParticle(ParticleTypes.FLAME, p.x, p.y, p.z, 0, 0, 0);
            }
        });
    }
}
