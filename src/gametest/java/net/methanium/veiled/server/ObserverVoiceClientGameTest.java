package net.methanium.veiled.server;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.voice.client.speaker.AudioType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.voice.VeiledSpatialVoice;
import net.methanium.veiled.client.voice.VoiceRenderParameters;
import net.methanium.veiled.client.voice.VoiceSpatialState;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.voice.ClientVoiceEventBridge;
import net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.server.audience.ObserverMode;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class ObserverVoiceClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var match = new ObserverTestMatch[1];
        try (var world = context.worldBuilder().createServer(net.methanium.veiled.TestServerProperties.ephemeralPort());
                var connection = world.connect()) {
            context.waitFor(client -> client.player != null && client.gui.screen() == null);
            var playerId = context.computeOnClient(client -> client.player.getUUID());
            try {
                world.runOnServer(server -> {
                    var manager = ServerRuntime.get(server);
                    match[0] = new ObserverTestMatch(manager, server.overworld(),
                        new PositionRegion(.5, -60, .5, 0, 0, 1), List.of(UUID.randomUUID()));
                    manager.observerLifecycle().observe(server.getPlayerList().getPlayer(playerId), ObserverMode.NORMAL);
                });
                context.waitFor(client -> ClientAudienceState.inObservedMatch());
                context.runOnClient(client -> {
                    try {
                        for (var type : List.of("de.maxhenkel.voicechat.voice.client.AudioChannel",
                                "de.maxhenkel.voicechat.voice.client.speaker.MonoALSpeaker",
                                "de.maxhenkel.voicechat.voice.client.speaker.FakeALSpeaker"))
                            Class.forName(type, true, getClass().getClassLoader());
                    } catch (ClassNotFoundException failure) {
                        throw new AssertionError("Pinned SVC audio adapter is unavailable", failure);
                    }
                    var previousMode = VoicechatClient.CLIENT_CONFIG.audioType.get();
                    try {
                        for (var mode : AudioType.values()) for (boolean whisper : new boolean[] { false, true }) {
                            VoicechatClient.CLIENT_CONFIG.audioType.set(mode);
                            VeiledSpatialVoice.tick(client);
                            if (ClientVoiceListeningState.profile() != AcousticListeningProfile.OBSERVER)
                                throw new AssertionError("Observer listening profile was not accepted in " + mode);
                            UUID speaker = UUID.randomUUID();
                            var state = spatialState();
                            state.publish(Map.of(speaker, route(false)));
                            var clear = new Sound(UUID.randomUUID(), speaker, whisper, new short[] { 12000, -12000, 6000 });
                            short[] original = clear.samples.clone();
                            ClientVoiceEventBridge.entitySound(clear.event());
                            if (clear.samples == clear.input || !Arrays.equals(original, clear.samples))
                                throw new AssertionError("Clear observer route changed PCM in " + mode);
                            state.publish(Map.of(speaker, route(true)));
                            var closed = new Sound(UUID.randomUUID(), speaker, whisper, original.clone());
                            ClientVoiceEventBridge.entitySound(closed.event());
                            if (closed.samples == closed.input || Arrays.equals(original, closed.samples)
                                    || closed.samples[0] != (short) Math.round(original[0] * portalGain()))
                                throw new AssertionError("Closed route did not copy and muffle PCM in " + mode);
                            state.clear();
                            var pending = new Sound(UUID.randomUUID(), speaker, whisper, original.clone());
                            ClientVoiceEventBridge.entitySound(pending.event());
                            if (pending.samples == pending.input || Arrays.equals(original, pending.samples))
                                throw new AssertionError("Pending route did not muffle PCM in " + mode);
                            for (short[] empty : new short[][] { null, new short[0] }) {
                                var cancelled = new Sound(UUID.randomUUID(), speaker, whisper, empty);
                                ClientVoiceEventBridge.entitySound(cancelled.event());
                                if (cancelled.writes != 0) throw new AssertionError("Null or empty PCM was replaced");
                            }
                            ClientVoiceEventBridge.audioReset();
                            var reset = new Sound(UUID.randomUUID(), speaker, whisper, original.clone());
                            ClientVoiceEventBridge.entitySound(reset.event());
                            if (reset.writes != 0 || ClientVoiceListeningState.profile() != null)
                                throw new AssertionError("Audio reset retained observer processing");
                        }
                    } finally {
                        VoicechatClient.CLIENT_CONFIG.audioType.set(previousMode);
                        VeiledSpatialVoice.reset();
                    }
                });
            } finally { world.runOnServer(server -> { if (match[0] != null) match[0].close(); }); }
        }
    }

    private static VoiceRenderParameters route(boolean portal) {
        return new VoiceRenderParameters(Vec3.ZERO, 1, 1, 1, 1, 1, "test", -1, -1, portal);
    }
    private static double portalGain() {
        try {
            var instance = VeiledSpatialVoice.class.getDeclaredField("instance"); instance.setAccessible(true);
            var settings = VeiledSpatialVoice.class.getDeclaredField("settings"); settings.setAccessible(true);
            return ((net.methanium.veiled.client.voice.VoiceSpatialSettings) settings.get(instance.get(null))).closedPortalGain();
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static VoiceSpatialState spatialState() {
        try {
            var instance = VeiledSpatialVoice.class.getDeclaredField("instance"); instance.setAccessible(true);
            var state = VeiledSpatialVoice.class.getDeclaredField("state"); state.setAccessible(true);
            return (VoiceSpatialState) state.get(instance.get(null));
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static final class Sound {
        final UUID channel, speaker;
        final boolean whisper;
        final short[] input;
        short[] samples;
        int writes;
        Sound(UUID channel, UUID speaker, boolean whisper, short[] samples) {
            this.channel = channel; this.speaker = speaker; this.whisper = whisper; this.input = samples; this.samples = samples;
        }
        ClientReceiveSoundEvent.EntitySound event() {
            return (ClientReceiveSoundEvent.EntitySound) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] { ClientReceiveSoundEvent.EntitySound.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> channel;
                    case "getEntityId" -> speaker;
                    case "isWhispering" -> whisper;
                    case "getDistance" -> 50F;
                    case "getRawAudio" -> samples;
                    case "setRawAudio" -> { samples = (short[]) args[0]; writes++; yield null; }
                    case "isCancellable", "cancel", "isCancelled" -> false;
                    case "getVoicechat" -> null;
                    default -> throw new AssertionError(method.getName());
                });
        }
    }
}
