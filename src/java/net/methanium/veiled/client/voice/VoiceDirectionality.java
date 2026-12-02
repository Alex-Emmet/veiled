package net.methanium.veiled.client.voice;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

public final class VoiceDirectionality {
    private VoiceDirectionality() {}

    public static double alignment(Vec3 forward, Vec3 toward) {
        if (forward.lengthSqr() < 1.0e-12 || toward.lengthSqr() < 1.0e-12) return 1;
        return Mth.clamp(forward.normalize().dot(toward.normalize()), -1, 1);
    }

    public static double directionalGain(double alignment, double rearGain, double frontGain) {
        double t = Mth.clamp((alignment + 1) * 0.5, 0, 1);
        return Mth.lerp(t * t * (3 - 2 * t), rearGain, frontGain);
    }

    public static double combinedGain(Vec3 speaker, Vec3 speakerForward, Vec3 listener, Vec3 listenerForward,
                                      Vec3 firstWaypoint, Vec3 apparentSource, VoiceDirectionSettings settings) {
        return directionalGain(alignment(speakerForward, firstWaypoint.subtract(speaker)),
                settings.speakerRearGain(), settings.speakerFrontGain())
            * directionalGain(alignment(listenerForward, apparentSource.subtract(listener)),
                settings.listenerRearGain(), settings.listenerFrontGain());
    }
}
