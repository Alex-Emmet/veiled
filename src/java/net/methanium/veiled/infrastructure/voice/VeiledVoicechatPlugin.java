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
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;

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
        registration.registerEvent(de.maxhenkel.voicechat.api.events.PlayerConnectedEvent.class, WaitingVoiceBindings::connected);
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
        var found = scopedEndpoint(player);
        if (found != null) {
            var snapshot = found.snapshot();
            var member = found.endpoint();
            VoiceTelemetry.Decision decision;
            if (snapshot.muted().contains(member.playerId())) {
                event.cancel(); decision = VoiceTelemetry.Decision.MICROPHONE_MUTED;
            } else if (member.managed() && !member.mayTransmit()) {
                event.cancel(); decision = VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING;
            } else {
                var contribution = member.contextId() == null
                    ? null
                    : snapshot.contributions().get(member.contextId());
                if (member.managed() && (contribution == null || !contribution.current(member))) {
                    event.cancel();
                    decision = VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING;
                } else {
                    decision = contribution != null && contribution.acoustics().pendingSources().contains(member.playerId())
                        ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED_PENDING_ACOUSTICS : VoiceTelemetry.Decision.MICROPHONE_ALLOWED;
                }
            }
            VoiceTelemetry.count(decision, true);
            return;
        }
        event.cancel();
        VoiceTelemetry.count(VoiceTelemetry.Decision.MICROPHONE_MISSING_ENDPOINT_DENY, true);
        return;
    }

    private static RoomVoiceRoutingSnapshot roomFor(de.maxhenkel.voicechat.api.VoicechatServerApi api) {
        for (var snapshot : VeiledVoiceRouting.servers().values())
            if (snapshot.room().apiIdentity() == api) return snapshot.room();
        return RoomVoiceRoutingSnapshot.publicLobby();
    }

    private record ScopedEndpoint(SpatialVoiceSnapshot snapshot, SpatialVoiceSnapshot.Endpoint endpoint) {}

    private static ScopedEndpoint scopedEndpoint(Object player) {
        for (var snapshot : VeiledVoiceRouting.servers().values()) {
            var member = snapshot.endpoint(player);
            if (member != null) return new ScopedEndpoint(snapshot, member);
        }
        return null;
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();

        Object player = sender == null ? null : sender.getPlayer().getPlayer();
        var found = scopedEndpoint(player);
        if (found != null) {
            var member = found.endpoint();
            if (member.managed()) {
                float candidate = found.snapshot().candidateDistance(member);
                event.setDistance(event.getPacket().isWhispering() ? Math.min(candidate, event.getDistance()) : candidate);
            }
            return;
        }
        event.setDistance(0);
        return;
    }

    private void onEntitySound(EntitySoundPacketEvent event) { filterSound(event, VoicePacketKind.ENTITY); }
    private void onLocationalSound(LocationalSoundPacketEvent event) { filterSound(event, VoicePacketKind.LOCATIONAL); }
    private void onStaticSound(StaticSoundPacketEvent event) { filterSound(event, VoicePacketKind.STATIC); }

    private void filterSound(SoundPacketEvent<?> event, VoicePacketKind packetKind) {

        var snapshots = VeiledVoiceRouting.servers();
        Object speaker = event.getSenderConnection() == null ? null : event.getSenderConnection().getPlayer().getPlayer();
        Object listener = event.getReceiverConnection() == null ? null : event.getReceiverConnection().getPlayer().getPlayer();
        for (var snapshot : snapshots.values()) {
            var from = snapshot.endpoint(speaker);
            var to = snapshot.endpoint(listener);
            if (from == null || to == null) continue;
            if (snapshot.muted().contains(from.playerId()) || from.managed() && !from.mayTransmit()
                    || to.managed() && to.status() != SpatialVoiceSnapshot.Status.ACTIVE) {
                event.cancel();
                VoiceTelemetry.count(snapshot.muted().contains(from.playerId())
                    ? VoiceTelemetry.Decision.MUTED : VoiceTelemetry.Decision.NON_TRANSMITTING, true);
                return;
            }
            if (snapshot.room().epoch() != null) {
                var senderConnection = event.getSenderConnection();
                var receiverConnection = event.getReceiverConnection();
                var decision = snapshot.room().route(from.playerId(), to.playerId(),
                    SoundPacketEvent.SOURCE_GROUP.equals(event.getSource()) ? "group" : "other",
                    senderConnection.getGroup() == null ? null : senderConnection.getGroup().getId(),
                    receiverConnection.getGroup() == null ? null : receiverConnection.getGroup().getId());
                if (decision != RoomVoiceRoutingSnapshot.Decision.DELEGATE) {
                    if (decision == RoomVoiceRoutingSnapshot.Decision.DENY) event.cancel();
                    VoiceTelemetry.count(decision == RoomVoiceRoutingSnapshot.Decision.DENY
                        ? VoiceTelemetry.Decision.ROOM_DENY : VoiceTelemetry.Decision.ROOM_ALLOW, true);
                    return;
                }
            }
            if (!SoundPacketEvent.SOURCE_PROXIMITY.equals(event.getSource())) {
                boolean denied = from.managed() || to.managed() || snapshot.muted().contains(from.playerId());
                if (from.managed() || to.managed() || snapshot.muted().contains(from.playerId())) {
                    if (SoundPacketEvent.SOURCE_GROUP.equals(event.getSource()) || SoundPacketEvent.SOURCE_SPECTATOR.equals(event.getSource()))
                        VeiledVoiceRouting.recordBypassCancellation();
                    else VeiledVoiceRouting.recordUnhandledMatchSource(event.getSource());
                    event.cancel();
                }
                VoiceTelemetry.count(denied ? VoiceTelemetry.Decision.NON_PROXIMITY_DENY : VoiceTelemetry.Decision.NON_PROXIMITY_ALLOW, true);
                return;
            }
            var decision = snapshot.proximity(speaker, listener);
            VeiledVoiceRouting.recordProximity(packetKind, decision != SpatialVoiceSnapshot.Decision.DENY);
            VoiceTelemetry.count(decision == SpatialVoiceSnapshot.Decision.DENY
                ? VoiceTelemetry.Decision.PROXIMITY_DENY : VoiceTelemetry.Decision.PROXIMITY_ALLOW, true);
            if (decision == SpatialVoiceSnapshot.Decision.DENY) event.cancel();
            return;
        }
        event.cancel();
        VoiceTelemetry.count(VoiceTelemetry.Decision.MISSING_ENDPOINT_DENY, true);
        return;
    }

    enum VoicePacketKind { ENTITY, LOCATIONAL, STATIC }
}
