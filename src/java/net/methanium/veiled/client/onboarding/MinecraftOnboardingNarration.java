package net.methanium.veiled.client.onboarding;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

final class MinecraftOnboardingNarration implements OnboardingNarration {
    @Override public Playback play(Lease lease, Identifier id) {
        var manager = Minecraft.getInstance().getSoundManager();
        if (manager.getSoundEvent(id) == null) return null;
        var sound = SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(id), 1.0F);
        if (manager.play(sound) != SoundEngine.PlayResult.STARTED) return null;
        return new Playback() {
            private boolean closed;

            @Override public Lease lease() { return lease; }

            @Override public Outcome outcome() {
                if (closed) return Outcome.FAILED;
                return manager.isActive(sound) ? Outcome.PLAYING : Outcome.FINISHED;
            }

            @Override public void close() {
                if (!closed) {
                    manager.stop(sound);
                    closed = true;
                }
            }
        };
    }
}
