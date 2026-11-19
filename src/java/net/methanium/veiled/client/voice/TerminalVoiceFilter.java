package net.methanium.veiled.client.voice;

import java.util.UUID;

// The PCM crossfade is normalized. The OpenAL adapter applies its total amplitude once.
final class TerminalVoiceFilter extends VoiceFilterChannels<TerminalVoiceFilter.Channel> {
    TerminalVoiceFilter() {
        super(Channel::new);
    }

    static final class Channel {
        private boolean initialized;
        private double source;
        private double target;

        synchronized short[] process(short[] input, TerminalVoiceEnvelope envelope) {
            var output = new short[input.length];
            double total = envelope.gain();
            for (int i = 0; i < input.length; i++) {
                if (!initialized) {
                    source = target = input[i];
                    initialized = true;
                }
                source += envelope.sourceAlpha() * (input[i] - source);
                target += envelope.targetAlpha() * (input[i] - target);
                double sample = total == 0 ? 0
                    : (source * envelope.sourceGain() + target * envelope.targetGain()) / total;
                output[i] = (short) Math.clamp(Math.round(sample), Short.MIN_VALUE, Short.MAX_VALUE);
            }
            return output;
        }
    }

    short[] process(UUID channel, short[] input, TerminalVoiceEnvelope envelope) {
        if (channel == null || input == null || input.length == 0) return input;
        return channel(channel).process(input, envelope);
    }
}
