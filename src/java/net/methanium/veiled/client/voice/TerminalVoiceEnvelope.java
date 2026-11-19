package net.methanium.veiled.client.voice;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceMix;
import net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState;

record TerminalVoiceEnvelope(double sourceGain, double targetGain, double sourceAlpha, double targetAlpha) {
    static TerminalVoiceEnvelope resolve(AcousticVoiceMix mix, VoiceRenderParameters parameters,
            VoiceSpatialSettings settings, boolean directional) {
        if (mix == null) return new TerminalVoiceEnvelope(0, 0, 1, 1);
        double source = mix.sourceGain();
        double sourceAlpha = 1;
        boolean observer = ClientVoiceListeningState.profile() == AcousticListeningProfile.OBSERVER;
        if (observer && (parameters == null || parameters.portalCrossed())) {
            source = Math.min(source, (1 - mix.progress()) * settings.closedPortalGain());
            sourceAlpha = settings.lowPassAlpha();
        }
        if (directional && settings.enabled() && parameters != null) {
            source *= Math.clamp(parameters.directionalGain(), 0, 1);
            if (!observer) source *= Math.clamp(parameters.transmissionGain(), 0, 1);
        }
        double distance = mix.targetCost() < 0 ? 1 : Math.clamp(
            (double) (mix.targetCost() - mix.clearCost()) / (mix.outerCost() - mix.clearCost()), 0, 1);
        return new TerminalVoiceEnvelope(source, mix.targetGain(), sourceAlpha,
            1 - distance * (1 - mix.farLowPassAlpha()));
    }

    double gain() { return sourceGain + targetGain; }
}
