package net.methanium.veiled.infrastructure.voice;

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
import de.maxhenkel.voicechat.api.packets.SoundPacket;
import java.util.UUID;

public final class VeiledVoicechatPlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() { return "veiled"; }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(de.maxhenkel.voicechat.api.events.JoinGroupEvent.class,event -> {
            var room = roomFor(event.getVoicechat());
            if (room.epoch() != null && (event.getConnection() == null || event.getGroup() == null
                    || !event.getGroup().getId().equals(room.groupId()) || !room.waiting().contains(event.getConnection().getPlayer().getUuid()))) event.cancel();
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.CreateGroupEvent.class,event -> {
            var room = roomFor(event.getVoicechat());
            if (room.epoch() != null && (event.getConnection() != null || event.getGroup() == null
                    || !event.getGroup().getId().equals(room.groupId()) || event.getVoicechat() != room.apiIdentity())) event.cancel();
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.PlayerConnectedEvent.class, event -> {
            DeviceVoiceRouting.voiceConnectionChanged(event.getVoicechat(), event.getConnection().getPlayer().getUuid(), true);
            WaitingVoiceBindings.connected(event);
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent.class,
            event -> DeviceVoiceRouting.voiceConnectionChanged(event.getVoicechat(), event.getPlayerUuid(), false));
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStartingEvent.class,
            net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints::starting);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent.class,
            event -> VoiceServerReadiness.started(event.getVoicechat()));
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent.class, event -> {
            VoiceServerReadiness.stopped(event.getVoicechat());
            net.methanium.veiled.infrastructure.voice.hosting.HostedVoiceEndpoints.stopped(event);
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent.class,
            net.methanium.veiled.infrastructure.voice.hosting.ClientHostedVoiceBridge::initializing);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent.class,
            event -> ClientVoiceStatusBridge.initialize(event.getVoicechat()));
        VeiledVoiceRouting.markPluginRegistered();
        registration.registerEvent(VoiceDistanceEvent.class, this::onVoiceDistance);
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophonePacket);
        // SVC 2.6.24+26.3 maps PlayerSoundPacket to EntitySoundPacketEvent and LocationSoundPacket to LocationalSoundPacketEvent.
        // VeiledVoicechatPluginTest checks these registrations when updating SVC.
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

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        var sender = event.getSenderConnection();
        Object player = sender == null ? null : sender.getPlayer().getPlayer();
        var frames = VeiledVoiceRouting.servers();
        var decision = ScopedVoicePolicy.microphone(frames.values(), player);
        if (decision == VoiceTelemetry.Decision.MICROPHONE_ALLOWED
                || decision == VoiceTelemetry.Decision.MICROPHONE_ALLOWED_PENDING_ACOUSTICS)
            DeviceVoiceRouting.microphone(event, player, frames);
        else event.cancel();
        VoiceTelemetry.count(decision, true);
    }

    private static RoomVoiceRoutingSnapshot roomFor(de.maxhenkel.voicechat.api.VoicechatServerApi api) {
        for (var snapshot : VeiledVoiceRouting.servers().values())
            if (snapshot.room().apiIdentity() == api) return snapshot.room();
        return RoomVoiceRoutingSnapshot.publicLobby();
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();
        Object player = sender == null ? null : sender.getPlayer().getPlayer();
        Float distance = ScopedVoicePolicy.distance(VeiledVoiceRouting.servers().values(), player);
        if (distance != null)
            event.setDistance(distance > 0 && event.getPacket().isWhispering() ? Math.min(distance, event.getDistance()) : distance);
    }

    private void onEntitySound(EntitySoundPacketEvent event) { filterSound(event, VoicePacketKind.ENTITY); }
    private void onLocationalSound(LocationalSoundPacketEvent event) { filterSound(event, VoicePacketKind.LOCATIONAL); }
    private void onStaticSound(StaticSoundPacketEvent event) { filterSound(event, VoicePacketKind.STATIC); }

    private void filterSound(SoundPacketEvent<?> event, VoicePacketKind packetKind) {
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        String rawSource = event.getSource();
        var source = switch (rawSource == null ? "" : rawSource) {
            case SoundPacketEvent.SOURCE_PROXIMITY -> ScopedVoicePolicy.Source.PROXIMITY;
            case SoundPacketEvent.SOURCE_GROUP -> ScopedVoicePolicy.Source.GROUP;
            case SoundPacketEvent.SOURCE_SPECTATOR -> ScopedVoicePolicy.Source.SPECTATOR;
            case SoundPacketEvent.SOURCE_PLUGIN -> ScopedVoicePolicy.Source.PLUGIN;
            default -> ScopedVoicePolicy.Source.UNKNOWN;
        };
        Object to = receiver == null ? null : receiver.getPlayer().getPlayer();
        if (source == ScopedVoicePolicy.Source.PLUGIN && sender == null && packetKind != VoicePacketKind.ENTITY
                && DeviceVoiceRouting.sendingDevicePacket() && receiver != null && receiver.isConnected()
                && !receiver.isDisabled() && !receiver.isInGroup() && event.getPacket() instanceof SoundPacket packet
                && DeviceVoiceRouting.allows(packet, to, event.getVoicechat())) return;

        // SVC calls this for each recipient after dequeue and immediately before its send path.
        var result = ScopedVoicePolicy.delivery(VeiledVoiceRouting.servers().values(),
            sender == null ? null : sender.getPlayer().getPlayer(), to,
            source, groupId(sender), groupId(receiver));
        boolean denied = result.decision() == SpatialVoiceSnapshot.Decision.DENY;
        if (denied) event.cancel();
        VoiceTelemetry.count(switch (result.reason()) {
            case MISSING_ENDPOINT -> VoiceTelemetry.Decision.MISSING_ENDPOINT_DENY;
            case MUTED -> VoiceTelemetry.Decision.MUTED;
            case NON_TRANSMITTING -> VoiceTelemetry.Decision.NON_TRANSMITTING;
            case ROOM -> denied ? VoiceTelemetry.Decision.ROOM_DENY : VoiceTelemetry.Decision.ROOM_ALLOW;
            case NON_PROXIMITY -> denied ? VoiceTelemetry.Decision.NON_PROXIMITY_DENY : VoiceTelemetry.Decision.NON_PROXIMITY_ALLOW;
            case PROXIMITY -> denied ? VoiceTelemetry.Decision.PROXIMITY_DENY : VoiceTelemetry.Decision.PROXIMITY_ALLOW;
        }, true);
        if (result.reason() == ScopedVoicePolicy.Reason.PROXIMITY) VeiledVoiceRouting.recordProximity(packetKind, !denied);
        if (result.reason() == ScopedVoicePolicy.Reason.NON_PROXIMITY && denied) {
            if (source == ScopedVoicePolicy.Source.GROUP || source == ScopedVoicePolicy.Source.SPECTATOR) VeiledVoiceRouting.recordBypassCancellation();
            else VeiledVoiceRouting.recordUnhandledMatchSource(rawSource);
        }
    }

    private static UUID groupId(de.maxhenkel.voicechat.api.VoicechatConnection connection) {
        var group = connection == null ? null : connection.getGroup();
        return group == null ? null : group.getId();
    }

    enum VoicePacketKind { ENTITY, LOCATIONAL, STATIC }
}
