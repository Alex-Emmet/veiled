package net.methanium.veiled.voice;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.VoiceDistanceEvent;
import java.util.UUID;
import net.methanium.veiled.acoustic.AcousticConstants;

public final class VeiledVoicechatPlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() { return "veiled"; }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(de.maxhenkel.voicechat.api.events.JoinGroupEvent.class,event -> {
            if (hosted(event.getConnection())) event.cancel();
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.PlayerConnectedEvent.class,event -> {
            if (hosted(event.getConnection()) && event.getConnection().isInGroup()) event.getConnection().setGroup(null);
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStartingEvent.class,
            net.methanium.veiled.voice.hosting.HostedVoiceEndpoints::starting);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent.class,
            net.methanium.veiled.voice.hosting.HostedVoiceEndpoints::stopped);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent.class,
            net.methanium.veiled.voice.hosting.ClientHostedVoiceBridge::initializing);
        VeiledVoiceRouting.markPluginRegistered();
        registration.registerEvent(VoiceDistanceEvent.class, this::onVoiceDistance);
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophonePacket);
        /*
         * SVC 2.6.24+26.3: ordinary PlayerSoundPacket -> EntitySoundPacketEvent;
         * LocationSoundPacket -> LocationalSoundPacketEvent.
         * Keep this registration contract covered by VeiledVoicechatPluginTest when updating SVC.
         */
        registration.registerEvent(EntitySoundPacketEvent.class, this::onEntitySound);
        registration.registerEvent(LocationalSoundPacketEvent.class, this::onLocationalSound);
        registration.registerEvent(StaticSoundPacketEvent.class, this::onStaticSound);
        registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, ClientVoiceEventBridge::entitySound);
        registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, ClientVoiceEventBridge::nonEntitySound);
        registration.registerEvent(ClientReceiveSoundEvent.StaticSound.class, ClientVoiceEventBridge::nonEntitySound);
        registration.registerEvent(OpenALSoundEvent.Post.class, ClientVoiceEventBridge::openALSound);
        registration.registerEvent(ClientVoicechatConnectionEvent.class,
            event -> ClientVoiceEventBridge.connectionChanged(event.isConnected()));
    }

    private static boolean hosted(de.maxhenkel.voicechat.api.VoicechatConnection connection) {
        return connection!=null && connection.getPlayer().getPlayer() instanceof net.minecraft.server.level.ServerPlayer player
            && net.methanium.veiled.server.hosting.HostedServerContexts.get(player.level().getServer())!=null;
    }

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        var sender = event.getSenderConnection();
        if (sender != null) {
            var speaker = sender.getPlayer().getUuid();
            var snapshot = VeiledVoiceRouting.snapshot();
            if (snapshot.participants().contains(speaker)) {
                var performance = net.methanium.veiled.debug.performance.PerformanceRegistry.shared;
                performance.add(net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_MATCH_MICROPHONE_PACKETS, 1);
                if (snapshot.pendingSources().contains(speaker)) performance.add(
                    net.methanium.veiled.debug.performance.PerformanceCounter.ACOUSTIC_PENDING_MICROPHONE_PACKETS, 1);
            }
        }
        if (sender != null && (VeiledVoiceRouting.snapshot().ordinaryObservers().contains(sender.getPlayer().getUuid())
                || VoiceModerationBridge.snapshot().muted(sender.getPlayer().getUuid()))) {
            event.cancel();
        }
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();
        if (sender != null && VeiledVoiceRouting.snapshot().maySpeak(sender.getPlayer().getUuid()))
            event.setDistance(AcousticConstants.MAX_HEARING_COST);
    }

    private void onEntitySound(EntitySoundPacketEvent event) { filterSound(event, VoicePacketKind.ENTITY); }
    private void onLocationalSound(LocationalSoundPacketEvent event) { filterSound(event, VoicePacketKind.LOCATIONAL); }
    private void onStaticSound(StaticSoundPacketEvent event) { filterSound(event, VoicePacketKind.STATIC); }

    private void filterSound(SoundPacketEvent<?> event, VoicePacketKind packetKind) {
        var snapshot = VeiledVoiceRouting.snapshot();
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        UUID speaker = sender == null ? null : sender.getPlayer().getUuid();
        UUID listener = receiver == null ? null : receiver.getPlayer().getUuid();

        // Ordinary observers never transmit, regardless of packet source.
        if (speaker != null && snapshot.ordinaryObservers().contains(speaker)) {
            event.cancel();
            return;
        }

        boolean speakerInMatch = speaker != null && snapshot.associatedWithMatch(speaker);
        boolean listenerInMatch = listener != null && snapshot.associatedWithMatch(listener);
        // Missing attribution must not bypass match protection.
        if (speaker == null || listener == null) {
            if (speakerInMatch || listenerInMatch) event.cancel();
            return;
        }

        String source = event.getSource();
        if (SoundPacketEvent.SOURCE_PROXIMITY.equals(source)) {
            if (!speakerInMatch && !listenerInMatch) return;
            boolean allowed = snapshot.canTransmit(speaker, listener);
            VeiledVoiceRouting.recordProximity(packetKind, allowed);
            if (!allowed) event.cancel();
            return;
        }
        if (SoundPacketEvent.SOURCE_GROUP.equals(source) || SoundPacketEvent.SOURCE_SPECTATOR.equals(source)) {
            if (speakerInMatch || listenerInMatch) {
                VeiledVoiceRouting.recordBypassCancellation();
                event.cancel();
            }
            return;
        }
        // Unknown sources, including plugin audio, must not bypass match acoustics.
        if (speakerInMatch || listenerInMatch) {
            VeiledVoiceRouting.recordUnhandledMatchSource(source);
            event.cancel();
        }
    }

    enum VoicePacketKind { ENTITY, LOCATIONAL, STATIC }
}
