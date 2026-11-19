package net.methanium.veiled.client.voice;

import net.methanium.veiled.client.session.*;

import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import de.maxhenkel.voicechat.voice.client.speaker.AudioType;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.infrastructure.voice.ClientVoiceEventBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

public final class VeiledSpatialVoice implements ClientVoiceEventBridge.Listener {
    private static final java.util.concurrent.atomic.AtomicLong playbackEpoch = new java.util.concurrent.atomic.AtomicLong();

    public static long playbackEpoch() { return playbackEpoch.get(); }

    private static VeiledSpatialVoice instance;
    private final VoiceSpatialSettings settings = VoiceSpatialSettings.load();
    private final VoiceChannelRegistry channels = new VoiceChannelRegistry();
    private final ObserverVoiceFilter observerFilter = new ObserverVoiceFilter();
    private final TerminalVoiceFilter terminalFilter = new TerminalVoiceFilter();
    private volatile boolean audioAllowed;
    private final VoiceSpatialState state = new VoiceSpatialState();
    private final VoiceOpenAlAdapter openAL = new VoiceOpenAlAdapter(state, settings);
    private final VoiceRenderCoordinator coordinator = new VoiceRenderCoordinator(state, settings);
    private final AtomicBoolean resetRequested = new AtomicBoolean();
    private ClientLevel level;
    private boolean normalMode;
    private boolean spatialAllowed;
    private net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile listeningProfile;

    private VeiledSpatialVoice() {}

    public static void initialize() {
        instance = new VeiledSpatialVoice();
        ClientVoiceEventBridge.install(instance);
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> chunksChanged(level, chunk.getPos().x(), chunk.getPos().z()));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> chunksChanged(level, chunk.getPos().x(), chunk.getPos().z()));
        if (instance.settings.debug()) VoiceAcousticDebug.register(instance.coordinator, instance.openAL);
    }

    public static void tick(Minecraft client) {
        if (instance == null) return;
        long started = ClientDiagnostics.start();
        long activeSpeakers = 0;
        try {
            var renderer = instance;
            var profile = listeningProfile(client);
            boolean normal = VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL;
            boolean allowed = ClientVoicePolicyState.matchSpatialProcessingAllowed();
            if (renderer.resetRequested.getAndSet(false) || renderer.level != client.level || renderer.normalMode != normal || renderer.spatialAllowed != allowed || renderer.listeningProfile != profile) {
                reset();
                renderer.level = client.level;
                renderer.normalMode = normal;
                renderer.spatialAllowed = allowed;
                renderer.listeningProfile = profile;
            }
            renderer.audioAllowed = allowed;
            ClientVoiceMixState.tick();
            net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.publish(profile);
            long timeout = (long) (renderer.settings.channelIdleSeconds() * 1.0e9);
            renderer.channels.prune(timeout);
            renderer.observerFilter.retain(renderer.channels.activeChannels());
            renderer.terminalFilter.retain(renderer.channels.activeChannels());
            renderer.openAL.prune(timeout);
            Set<UUID> active = renderer.channels.activeSpeakers();
            if (client.level != null) {
                active = active.stream().filter(id -> client.level.getPlayerByUUID(id) != null)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
                // Buffered audio still needs policy attribution after its player entity disappears.
                // Only route state is dropped now; channel mappings expire with the idle timeout.
            }
            activeSpeakers = active.size();
            renderer.coordinator.tick(client, active, allowed && (renderer.settings.enabled() && normal
                || profile == net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER));
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_TICK, started, activeSpeakers);
        }
    }

    private static net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile listeningProfile(Minecraft client) {
        if (client.player == null || !net.methanium.veiled.client.session.ClientAudienceState.inMatchDimension()) return null;
        return switch (net.methanium.veiled.client.session.ClientAudienceState.presence(client.player.getUUID())) {
            case OBSERVER, ADMIN_OBSERVER -> net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
            case LIVING, DEAD -> net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT;
            case LOBBY -> null;
        };
    }

    @Override public void onEntitySound(ClientReceiveSoundEvent.EntitySound event) {
        if (event.getId() == null || event.getEntityId() == null) return;
        if (channels.observe(event)) { observerFilter.forget(event.getId()); terminalFilter.forget(event.getId()); }
        if (ClientVoiceMixState.active()) {
            var mix = ClientVoiceMixState.mix(event.getEntityId(), event.getDistance());
            short[] samples = event.getRawAudio();
            if (samples != null && samples.length > 0) {
                var envelope = TerminalVoiceEnvelope.resolve(mix, state.get(event.getEntityId()), settings,
                    VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL);
                event.setRawAudio(terminalFilter.process(event.getId(), samples, envelope));
            }
            return;
        }
        if (!audioAllowed) return;
        if (net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.profile()
                != net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER) return;
        short[] input = event.getRawAudio();
        if (input == null || input.length == 0) return;
        var parameters = state.get(event.getEntityId());
        boolean muffled = parameters == null || parameters.portalCrossed();
        double alpha = muffled ? settings.lowPassAlpha() : 1;
        double gain = muffled ? settings.closedPortalGain() : 1;
        event.setRawAudio(observerFilter.process(event.getId(), input, alpha, gain));
    }
    @Override public void onLocationalSound(ClientReceiveSoundEvent.LocationalSound event) {
        UUID speaker = channels.speaker(event.getId());
        if (!ClientVoiceMixState.active() || speaker == null) { onNonEntitySound(event.getId()); return; }
        var envelope = TerminalVoiceEnvelope.resolve(ClientVoiceMixState.mix(speaker, event.getDistance()),
            state.get(speaker), settings, VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL);
        event.setRawAudio(terminalFilter.process(event.getId(), event.getRawAudio(), envelope));
    }

    public static void terminalChannel(UUID channel, UUID speaker, float distance) {
        if (instance != null && instance.channels.observe(channel, speaker, distance)) {
            instance.terminalFilter.forget(channel);
            instance.observerFilter.forget(channel);
        }
    }

    @Override public void onNonEntitySound(UUID channel) { channels.forget(channel); observerFilter.forget(channel); terminalFilter.forget(channel); }

    @Override public void onOpenALSound(OpenALSoundEvent.Post event) {
        openAL.render(event, channels.speaker(event.getChannelId()),
            VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL && audioAllowed, channels.distance(event.getChannelId()));
    }

    @Override public void onConnectionChanged(boolean connected) {
        if (!connected) requestReset();
    }

    @Override public void onAudioReset() {
        requestReset();
    }

    @Override public void onSourceClosed(int source) { openAL.sourceClosed(source); observerFilter.clear(); terminalFilter.clear(); }

    private void requestReset() {
        playbackEpoch.incrementAndGet();
        ClientVoiceMixState.invalidate();
        audioAllowed = false;
        channels.clear();
        observerFilter.clear();
        terminalFilter.clear();
        state.clear();
        net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.clear();
        openAL.reset();
        resetRequested.set(true);
    }

    public static void geometryChanged(ClientLevel level, BlockPos pos) {
        if (instance != null && instance.level == level && ClientVoicePolicyState.matchSpatialProcessingAllowed()) {
            ClientVoiceMixState.invalidate();
            // Neighboring cells may have connected fence or other contextual shapes.
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
                instance.coordinator.geometryChanged(pos.offset(x, y, z));
        }
    }

    private static void chunksChanged(ClientLevel level, int x, int z) {
        if (instance != null && instance.level == level && ClientVoicePolicyState.matchSpatialProcessingAllowed()) {
            ClientVoiceMixState.invalidate();
            instance.coordinator.chunksChanged(x, z);
        }
    }

    public static void resetTerminalFilters() {
        playbackEpoch.incrementAndGet();
        if (instance != null) { instance.terminalFilter.clear(); instance.observerFilter.clear(); }
    }

    public static boolean terminalChannel(UUID channel) {
        return instance != null && ClientVoiceMixState.active() && instance.channels.speaker(channel) != null;
    }

    public static void reset() {
        playbackEpoch.incrementAndGet();
        ClientVoiceMixState.clear();
        net.methanium.veiled.infrastructure.voice.ClientVoiceListeningState.clear();
        if (instance == null) return;
        instance.audioAllowed = false;
        instance.channels.clear();
        instance.observerFilter.clear();
        instance.terminalFilter.clear();
        instance.coordinator.reset();
        instance.state.clear();
        instance.openAL.reset();
        instance.listeningProfile = null;
        instance.level = null;
    }

    public static void shutdown() {
        if (instance == null) return;
        reset();
        instance.coordinator.close();
        ClientVoiceEventBridge.uninstall();
        instance = null;
    }
}
