package net.methanium.veiled.client.voice;

import java.util.UUID;

final class ObserverVoiceFilter extends VoiceFilterChannels<ObserverVoiceFilter.Channel> {
    ObserverVoiceFilter() {
        super(Channel::new);
    }

    static final class Channel {
        private boolean initialized;
        private double previous;

        synchronized short[] process(short[] input, double alpha, double gain) {
            var output = new short[input.length];
            for (int i = 0; i < input.length; i++) {
                if (!initialized) {
                    previous = input[i];
                    initialized = true;
                }
                previous += alpha * (input[i] - previous);
                output[i] = (short) Math.clamp(Math.round(previous * gain), Short.MIN_VALUE, Short.MAX_VALUE);
            }
            return output;
        }
    }
    short[] process(UUID channel, short[] samples, double alpha, double gain) {
        if (!(alpha > 0 && alpha <= 1) || !(gain > 0 && gain <= 1))
            throw new IllegalArgumentException("Invalid observer transmission envelope");
        if (channel == null || samples == null || samples.length == 0) return samples;
        return channel(channel).process(samples, alpha, gain);
    }
}
