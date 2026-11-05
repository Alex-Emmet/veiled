package net.methanium.veiled.client.voice;

public record VoiceDirectionSettings(double speakerRearGain, double speakerFrontGain,
                                     double listenerRearGain, double listenerFrontGain) {
    public VoiceDirectionSettings {
        if (!Double.isFinite(speakerRearGain) || !Double.isFinite(speakerFrontGain)
                || !Double.isFinite(listenerRearGain) || !Double.isFinite(listenerFrontGain)
                || speakerRearGain < 0 || speakerRearGain > speakerFrontGain
                || listenerRearGain < 0 || listenerRearGain > listenerFrontGain) {
            throw new IllegalArgumentException("Invalid voice direction gains");
        }
    }
}
