package net.methanium.veiled.client.voice;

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
import net.methanium.veiled.voice.ClientVoiceEventBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

public final class VeiledSpatialVoice implements ClientVoiceEventBridge.Listener {
    private static VeiledSpatialVoice instance;
    private final VoiceSpatialSettings settings = VoiceSpatialSettings.load();
    private final VoiceChannelRegistry channels = new VoiceChannelRegistry();
    private final VoiceSpatialState state = new VoiceSpatialState();
    private final VoiceOpenAlAdapter openAL = new VoiceOpenAlAdapter(state, settings);
    private final VoiceRenderCoordinator coordinator = new VoiceRenderCoordinator(state, settings);
    private final AtomicBoolean resetRequested = new AtomicBoolean();
    private ClientLevel level;
    private boolean normalMode;
    private boolean spatialAllowed;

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
            boolean normal = VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL;
            boolean allowed = ClientVoicePolicyState.matchSpatialProcessingAllowed();
            if (renderer.resetRequested.getAndSet(false) || renderer.level != client.level || renderer.normalMode != normal || renderer.spatialAllowed != allowed) {
                reset();
                renderer.level = client.level;
                renderer.normalMode = normal;
                renderer.spatialAllowed = allowed;
            }
            long timeout = (long) (renderer.settings.channelIdleSeconds() * 1.0e9);
            renderer.channels.prune(timeout);
            renderer.openAL.prune(timeout);
            Set<UUID> active = renderer.channels.activeSpeakers();
            if (client.level != null) {
                active = active.stream().filter(id -> client.level.getPlayerByUUID(id) != null)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
                // Buffered audio still needs policy attribution after its player entity disappears.
                // Only route state is dropped now; channel mappings expire with the idle timeout.
            }
            activeSpeakers = active.size();
            renderer.coordinator.tick(client, active, renderer.settings.enabled() && normal && allowed);
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.VOICE_TICK, started, activeSpeakers);
        }
    }

    @Override public void onEntitySound(ClientReceiveSoundEvent.EntitySound event) {
        if (ClientVoicePolicyState.matchSpatialProcessingAllowed()) channels.observe(event);
    }
    @Override public void onNonEntitySound(UUID channel) { channels.forget(channel); }

    @Override public void onOpenALSound(OpenALSoundEvent.Post event) {
        openAL.render(event, channels.speaker(event.getChannelId()),
            VoicechatClient.CLIENT_CONFIG.audioType.get() == AudioType.NORMAL && ClientVoicePolicyState.matchSpatialProcessingAllowed());
    }

    @Override public void onConnectionChanged(boolean connected) {
        if (!connected) requestReset();
    }

    @Override public void onAudioReset() {
        requestReset();
    }

    @Override public void onSourceClosed(int source) { openAL.sourceClosed(source); }

    private void requestReset() {
        channels.clear();
        state.clear();
        openAL.reset();
        resetRequested.set(true);
    }

    public static void geometryChanged(ClientLevel level, BlockPos pos) {
        if (instance != null && instance.level == level && ClientVoicePolicyState.matchSpatialProcessingAllowed()) {
            // Neighboring cells may have connected fence or other contextual shapes.
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++)
                instance.coordinator.geometryChanged(pos.offset(x, y, z));
        }
    }

    private static void chunksChanged(ClientLevel level, int x, int z) {
        if (instance != null && instance.level == level && ClientVoicePolicyState.matchSpatialProcessingAllowed()) instance.coordinator.chunksChanged(x, z);
    }

    public static void reset() {
        if (instance == null) return;
        instance.channels.clear();
        instance.coordinator.reset();
        instance.state.clear();
        instance.openAL.reset();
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
