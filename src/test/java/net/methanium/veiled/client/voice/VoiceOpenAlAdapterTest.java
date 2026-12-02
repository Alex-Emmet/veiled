package net.methanium.veiled.client.voice;

import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.voice.ClientVoiceGainState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import static org.junit.jupiter.api.Assertions.*;

/** Numeric OpenAL integration checks. Run with ALSOFT_DRIVERS=null; these cannot test perceived audio. */
class VoiceOpenAlAdapterTest {
    private long device, context;
    private int source;
    private final UUID speaker = UUID.randomUUID(), channel = UUID.randomUUID();
    private final VoiceSpatialState state = new VoiceSpatialState();
    private VoiceOpenAlAdapter adapter;

    @BeforeEach void openContext() {
        device = ALC10.alcOpenDevice((java.nio.ByteBuffer) null);
        assertNotEquals(0, device, "Run OpenAL tests with ALSOFT_DRIVERS=null");
        var capabilities = ALC.createCapabilities(device);
        context = ALC10.alcCreateContext(device, (java.nio.IntBuffer) null);
        assertTrue(ALC10.alcMakeContextCurrent(context));
        AL.createCapabilities(capabilities);
        source = AL10.alGenSources();
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
        AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 10);
        AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, 30);
        var d = VoiceSpatialSettings.defaults();
        adapter = new VoiceOpenAlAdapter(state, new VoiceSpatialSettings(true, d.direction(), d.capturePadding(),
            d.maximumSpan(), d.captureCellsPerTick(), d.maximumExpandedNodes(), d.movementThreshold(), d.channelIdleSeconds(),
            1.0e-12, d.routeSwitchSeconds(), d.routeHysteresis(), d.obstructedGain(), 0, d.maximumGain(), true));
    }

    @AfterEach void closeContext() {
        ClientVoiceGainState.clear();
        if (context != 0) {
            AL10.alDeleteSources(source);
            ALC10.alcMakeContextCurrent(0);
            ALC10.alcDestroyContext(context);
        }
        if (device != 0) ALC10.alcCloseDevice(device);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private OpenALSoundEvent.Post event(UUID id) {
        var position = proxy(Position.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getX" -> 20.0;
            case "getY", "getZ" -> 0.0;
            default -> null;
        });
        return proxy(OpenALSoundEvent.Post.class, (ignored, method, arguments) -> switch (method.getName()) {
            case "getSource" -> source;
            case "getChannelId" -> id;
            case "getPosition" -> position;
            default -> null;
        });
    }

    private void play(boolean normal) {
        // SVC rewrites its base gain and physical position before every Post event.
        AL10.alSourcef(source, AL10.AL_GAIN, 0.8f);
        AL10.alSource3f(source, AL10.AL_POSITION, 20, 0, 0);
        adapter.render(event(channel), speaker, normal, 30);
    }

    private void parameters(double directional) {
        state.publish(Map.of(speaker, new VoiceRenderParameters(new Vec3(2, 0, 0), 25, 1, directional, 1, 1)));
    }

    @Test void appliesPolicyOnceAndUsesFullPathRatherThanVirtualDistance() {
        ClientVoiceGainState.replace(Map.of(speaker, 2.0));
        parameters(0.5);
        play(true);
        play(true);
        assertEquals(0.2, AL10.alGetSourcef(source, AL10.AL_GAIN), 1.0e-5);
        play(true);
        assertEquals(0.2, AL10.alGetSourcef(source, AL10.AL_GAIN), 1.0e-5);
        assertEquals(0, AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR));
        assertEquals(AL10.AL_NO_ERROR, AL10.alGetError());
    }

    @Test void firstCallbackStartsAtTheCalculatedGain() {
        parameters(0.5);
        play(true);
        assertEquals(0.1, AL10.alGetSourcef(source, AL10.AL_GAIN), 1.0e-5);
    }

    @Test void doesNotConsumeAnOpenAlErrorFromAnotherCallback() {
        AL10.alSourcei(source, Integer.MAX_VALUE, 1);
        parameters(1);
        play(true);
        assertEquals(AL10.AL_INVALID_ENUM, AL10.alGetError());
    }

    @Test void policyMuteIsImmediateAndAttentionDoesNotMoveSource() {
        parameters(1);
        play(true);
        play(true);
        float[] before = new float[3], after = new float[3];
        AL10.alGetSourcefv(source, AL10.AL_POSITION, before);
        parameters(0.8);
        play(true);
        AL10.alGetSourcefv(source, AL10.AL_POSITION, after);
        assertArrayEquals(before, after);
        ClientVoiceGainState.replace(Map.of(speaker, 0.0));
        play(true);
        assertEquals(0, AL10.alGetSourcef(source, AL10.AL_GAIN));
    }

    @Test void missingParametersAndUnknownReusedChannelRestoreOriginalRolloff() {
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0.7f);
        parameters(1);
        play(true);
        state.clear();
        play(true);
        assertEquals(0.7f, AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR), 1.0e-6);
        parameters(1);
        play(true);
        adapter.reset();
        adapter.render(event(UUID.randomUUID()), null, true, 30);
        assertEquals(0.7f, AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR), 1.0e-6);
    }

    @Test void unsupportedModeAndRelativeSourcesKeepOrdinaryPlayback() {
        parameters(1);
        play(true);
        play(false);
        assertEquals(1, AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR));
        assertEquals(0.8f, AL10.alGetSourcef(source, AL10.AL_GAIN));
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
        play(true);
        assertEquals(1, AL10.alGetSourcef(source, AL10.AL_ROLLOFF_FACTOR));
    }
}
