package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.methanium.veiled.infrastructure.voice.ClientVoiceGainState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALCapabilities;

// Audio callbacks use immutable state without world reads, geometry locks or waits.
public final class VoiceOpenAlAdapter {
    private record Source(ALCapabilities context, int handle) {}
    public record Diagnostic(UUID speaker, double perceptualGain, double finalGain) {}
    private static final class Playback {
        final UUID speaker;
        final Source source;
        Vec3 position;
        double gain;
        String route;
        long switchNanos;
        boolean switched;
        volatile long lastNanos;
        Playback(UUID speaker, Source source, VoiceRenderParameters parameters, double initialGain, long now) {
            this.speaker = speaker;
            this.source = source;
            position = parameters.apparentPosition();
            route = parameters.routeKey();
            gain = initialGain;
            lastNanos = now;
        }
    }

    private final VoiceSpatialState state;
    private final VoiceSpatialSettings settings;
    // Context and source lifetime matter. An integer source ID alone is not an identity.
    private final ConcurrentHashMap<Source, Float> originalRolloff = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Playback> playback = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Diagnostic> diagnostics = new ConcurrentHashMap<>();
    private volatile long callbackNanos;

    public VoiceOpenAlAdapter(VoiceSpatialState state, VoiceSpatialSettings settings) {
        this.state = state;
        this.settings = settings;
    }

    public void render(OpenALSoundEvent.Post event, UUID speaker, boolean normalMode, float packetDistance) {
        long started = System.nanoTime();
        try { renderSound(event, speaker, normalMode, packetDistance); }
        finally {
            callbackNanos = System.nanoTime() - started;
            net.methanium.veiled.infrastructure.voice.VoiceTelemetry.record(net.methanium.veiled.infrastructure.voice.VoiceTelemetry.Interval.AUDIO_CALLBACK, callbackNanos);
        }
    }

    private void renderSound(OpenALSoundEvent.Post event, UUID speaker, boolean normalMode, float packetDistance) {
        int source = event.getSource();
        var key = new Source(AL.getCapabilities(), source);
        if (speaker == null) {
            restoreSource(event, key);
            if (ClientVoiceMixState.active()) AL10.alSourcef(source, AL10.AL_GAIN, 0);
            return;
        }
        float baseGain = AL10.alGetSourcef(source, AL10.AL_GAIN);
        double policy = ClientVoiceGainState.gain(speaker);
        if (ClientVoiceMixState.active()) {
            var mix = ClientVoiceMixState.mix(speaker, packetDistance);
            var envelope = TerminalVoiceEnvelope.resolve(mix, state.get(speaker), settings, normalMode);
            double gain = VoiceDistanceAttenuation.compose(baseGain, policy, envelope.gain(), settings.maximumGain());
            originalRolloff.computeIfAbsent(key, ignored -> AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR));
            AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
            AL10.alSourcef(source, AL10.AL_GAIN, (float) gain);
            record(event, speaker, envelope.gain(), gain);
            return;
        }
        var parameters = state.get(speaker);
        UUID channel = event.getChannelId();
        if (!normalMode || !settings.enabled() || parameters == null || channel == null || event.getPosition() == null
                || AL10.alGetSourcei(source, AL10.AL_SOURCE_RELATIVE) != AL10.AL_FALSE) {
            restoreSource(event, key);
            if (channel != null) playback.remove(channel);
            double gain = VoiceDistanceAttenuation.compose(baseGain, policy, 1, settings.maximumGain());
            AL10.alSourcef(source, AL10.AL_GAIN, (float) gain);
            record(event, speaker, 1, gain);
            return;
        }

        double reference = AL10.alGetSourcef(source, AL10.AL_REFERENCE_DISTANCE);
        double maximum = AL10.alGetSourcef(source, AL10.AL_MAX_DISTANCE);
        double target = Math.max(settings.attenuationFloor(),
                VoiceDistanceAttenuation.linearClamped(parameters.pathLength(), reference, maximum))
            * (net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.profile()
                == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER ? 1 : parameters.transmissionGain())
            * parameters.directionalGain();
        long now = System.nanoTime();
        if (parameters.endpointsObservedNanos() != -1) net.methanium.veiled.infrastructure.voice.VoiceTelemetry.record(
            net.methanium.veiled.infrastructure.voice.VoiceTelemetry.Interval.ENDPOINT_AGE, now - parameters.endpointsObservedNanos());
        if (parameters.geometryCapturedNanos() != -1) net.methanium.veiled.infrastructure.voice.VoiceTelemetry.record(
            net.methanium.veiled.infrastructure.voice.VoiceTelemetry.Interval.GEOMETRY_AGE, now - parameters.geometryCapturedNanos());
        Playback current = playback.get(channel);
        if (current == null || !current.speaker.equals(speaker) || !current.source.equals(key)) {
            current = new Playback(speaker, key, parameters, target, now);
            playback.put(channel, current);
        }
        double seconds = Math.clamp((now - current.lastNanos) * 1.0e-9, 0, 0.25);
        current.lastNanos = now;
        if (!current.route.equals(parameters.routeKey()) && current.switchNanos == 0) {
            current.switchNanos = now;
            current.switched = false;
        }
        double transition = 1;
        if (current.switchNanos != 0) {
            double phase = (now - current.switchNanos) * 1.0e-9 / settings.routeSwitchSeconds();
            if (!current.switched && phase >= 0.5) {
                current.position = parameters.apparentPosition();
                current.route = parameters.routeKey();
                current.switched = true;
            }
            transition = Math.clamp(Math.abs(phase * 2 - 1), 0, 1);
            if (phase >= 1) current.switchNanos = 0;
        } else {
            double alpha = -Math.expm1(-seconds / settings.smoothingSeconds());
            current.position = current.position.lerp(parameters.apparentPosition(), alpha);
        }
        current.gain = VoiceDistanceAttenuation.smooth(current.gain, target, seconds, settings.smoothingSeconds());
        double gain = VoiceDistanceAttenuation.compose(baseGain, policy, current.gain * transition, settings.maximumGain());
        originalRolloff.computeIfAbsent(key, ignored -> AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR));
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
        AL10.alSource3f(source, AL10.AL_POSITION, (float) current.position.x, (float) current.position.y, (float) current.position.z);
        AL10.alSourcef(source, AL10.AL_GAIN, (float) gain);
        record(event, speaker, current.gain * transition, gain);
    }

    private void restoreSource(OpenALSoundEvent.Post event, Source key) {
        var originalRolloffFactor = originalRolloff.remove(key);
        if (originalRolloffFactor == null) return;
        int source = event.getSource();
        if (AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR) == 0)
            AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, originalRolloffFactor);
        var original = event.getPosition();
        if (original != null && AL10.alGetSourcei(source, AL10.AL_SOURCE_RELATIVE) == AL10.AL_FALSE)
            AL10.alSource3f(source, AL10.AL_POSITION, (float) original.getX(),
                (float) original.getY(), (float) original.getZ());
    }

    private void record(OpenALSoundEvent.Post event, UUID speaker, double perceptual, double gain) {
        if (settings.debug() && event.getChannelId() != null)
            diagnostics.put(event.getChannelId(), new Diagnostic(speaker, perceptual, gain));
    }

    public java.util.Map<UUID, Diagnostic> diagnostics() { return java.util.Map.copyOf(diagnostics); }
    public long callbackNanos() { return callbackNanos; }

    public void sourceClosed(int source) {
        var key = new Source(AL.getCapabilities(), source);
        originalRolloff.remove(key);
        playback.entrySet().removeIf(entry -> entry.getValue().source.equals(key));
        diagnostics.keySet().retainAll(playback.keySet());
    }

    public void prune(long timeout) {
        long now = System.nanoTime();
        playback.entrySet().removeIf(entry -> now - entry.getValue().lastNanos > timeout);
        diagnostics.keySet().retainAll(playback.keySet());
    }

    public void reset() {
        playback.clear();
        diagnostics.clear();
        // Retain restoration records until the next callback. Reset may not own an OpenAL context.
    }
}
