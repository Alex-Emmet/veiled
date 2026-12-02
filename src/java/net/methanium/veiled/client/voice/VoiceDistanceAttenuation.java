package net.methanium.veiled.client.voice;

public final class VoiceDistanceAttenuation {
    private VoiceDistanceAttenuation() {}

    public static double linearClamped(double length, double reference, double maximum) {
        if (!Double.isFinite(length) || !Double.isFinite(reference) || !Double.isFinite(maximum)
                || maximum <= reference) return 1;
        return Math.clamp((maximum - length) / (maximum - reference), 0, 1);
    }

    public static double compose(double base, double policy, double perceptual, double limit) {
        if (policy == 0) return 0;
        double gain = base * policy * perceptual;
        return Double.isFinite(gain) ? Math.clamp(gain, 0, limit) : 0;
    }

    public static double smooth(double current, double target, double seconds, double timeConstant) {
        return timeConstant <= 0 ? target : current + -Math.expm1(-seconds / timeConstant) * (target - current);
    }
}
