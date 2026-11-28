package net.methanium.veiled.client.voice;

public final class RadioVoiceFilter {
    private float filtered;
    private int noise;

    public RadioVoiceFilter(int seed) {
        noise = seed | 1;
    }

    public void apply(short[] samples, int clarity) {
        if (samples.length == 0) return;
        if (clarity == 100) {
            filtered = samples[samples.length - 1];
            return;
        }

        float tuning = clarity / 100F;
        float detune = 1 - tuning;
        float alpha = 0.045F + 0.72F * tuning * tuning;
        float gain = 1 - 0.55F * detune;
        float hiss = 0.065F * detune * detune;
        for (int i = 0; i < samples.length; i++) {
            var sample = samples[i];
            filtered += alpha * (sample - filtered);
            noise ^= noise << 13;
            noise ^= noise >>> 17;
            noise ^= noise << 5;
            float output = gain * (sample + detune * (filtered - sample)) + hiss * ((noise >>> 16) - 32768);
            samples[i] = (short) Math.clamp(Math.round(output), Short.MIN_VALUE, Short.MAX_VALUE);
        }
    }
}
