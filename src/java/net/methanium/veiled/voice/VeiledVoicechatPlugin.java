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
            var room = VeiledVoiceRouting.scopedRouting() ? roomFor(event.getVoicechat()) : VeiledVoiceRouting.routingSnapshot().room();
            if (room.epoch() != null && (event.getConnection() == null || event.getGroup() == null
                    || !event.getGroup().getId().equals(room.groupId()) || !room.waiting().contains(event.getConnection().getPlayer().getUuid()))) event.cancel();
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.CreateGroupEvent.class,event -> {
            var room = VeiledVoiceRouting.scopedRouting() ? roomFor(event.getVoicechat()) : VeiledVoiceRouting.routingSnapshot().room();
            if (room.epoch() != null && (event.getConnection() != null || event.getGroup() == null
                    || !event.getGroup().getId().equals(room.groupId()) || event.getVoicechat() != room.apiIdentity())) event.cancel();
        });
        registration.registerEvent(de.maxhenkel.voicechat.api.events.PlayerConnectedEvent.class, WaitingVoiceBindings::connected);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStartingEvent.class,
            net.methanium.veiled.voice.hosting.HostedVoiceEndpoints::starting);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent.class,
            net.methanium.veiled.voice.hosting.HostedVoiceEndpoints::stopped);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent.class,
            net.methanium.veiled.voice.hosting.ClientHostedVoiceBridge::initializing);
        registration.registerEvent(de.maxhenkel.voicechat.api.events.ClientVoicechatInitializationEvent.class,
            event -> ClientVoiceStatusBridge.initialize(event.getVoicechat()));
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

    private void onMicrophonePacket(MicrophonePacketEvent event) {
        var sender = event.getSenderConnection();
        if (VeiledVoiceRouting.scopedRouting()) {
            Object player = sender == null ? null : sender.getPlayer().getPlayer();
            var snapshots = VeiledVoiceRouting.servers();
            for (var snapshot : snapshots.values()) {
                var member = snapshot.endpoint(player);
                if (member == null) continue;
                VoiceTelemetry.Decision decision;
                if (snapshot.muted().contains(member.playerId())) {
                    event.cancel(); decision = VoiceTelemetry.Decision.MICROPHONE_MUTED;
                } else if (member.managed() && !member.mayTransmit()) {
                    event.cancel(); decision = VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING;
                } else {
                    var contribution = member.contextId() == null
                        ? null
                        : snapshot.contributions().get(member.contextId());
                    decision = !member.managed() ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED
                        : contribution == null ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED_MISSING_CONTRIBUTION
                        : !contribution.current(member) ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED_STALE_CONTRIBUTION
                        : contribution.acoustics().pendingSources().contains(member.playerId())
                            ? VoiceTelemetry.Decision.MICROPHONE_ALLOWED_PENDING_ACOUSTICS : VoiceTelemetry.Decision.MICROPHONE_ALLOWED;
                }
                VoiceTelemetry.count(decision, true);
                return;
            }
            event.cancel();
            VoiceTelemetry.count(VoiceTelemetry.Decision.MICROPHONE_MISSING_ENDPOINT_DENY, true);
            return;
        }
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
        boolean observer = sender != null && VeiledVoiceRouting.snapshot().ordinaryObservers().contains(sender.getPlayer().getUuid());
        boolean muted = !observer && sender != null && VoiceModerationBridge.snapshot().muted(sender.getPlayer().getUuid());
        if (observer || muted) {
            event.cancel();
            VoiceTelemetry.count(observer ? VoiceTelemetry.Decision.MICROPHONE_NON_TRANSMITTING : VoiceTelemetry.Decision.MICROPHONE_MUTED, false);
        } else {
            VoiceTelemetry.count(VoiceTelemetry.Decision.MICROPHONE_ALLOWED, false);
        }
    }

    private static RoomVoiceRoutingSnapshot roomFor(de.maxhenkel.voicechat.api.VoicechatServerApi api) {
        for (var snapshot : VeiledVoiceRouting.servers().values())
            if (snapshot.room().apiIdentity() == api) return snapshot.room();
        return RoomVoiceRoutingSnapshot.publicLobby();
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();
        if (VeiledVoiceRouting.scopedRouting()) {
            Object player = sender == null ? null : sender.getPlayer().getPlayer();
            var snapshots = VeiledVoiceRouting.servers();
            for (var snapshot : snapshots.values()) {
                var member = snapshot.endpoint(player);
                if (member == null) continue;
                if (member.managed()) event.setDistance(member.mayTransmit() ? AcousticConstants.MAX_HEARING_COST : 0);
                return;
            }
            event.setDistance(0);
            return;
        }
        if (sender != null && VeiledVoiceRouting.snapshot().maySpeak(sender.getPlayer().getUuid()))
            event.setDistance(AcousticConstants.MAX_HEARING_COST);
    }

    private void onEntitySound(EntitySoundPacketEvent event) { filterSound(event, VoicePacketKind.ENTITY); }
    private void onLocationalSound(LocationalSoundPacketEvent event) { filterSound(event, VoicePacketKind.LOCATIONAL); }
    private void onStaticSound(StaticSoundPacketEvent event) { filterSound(event, VoicePacketKind.STATIC); }

    private void filterSound(SoundPacketEvent<?> event, VoicePacketKind packetKind) {
        if (VeiledVoiceRouting.scopedRouting()) {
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
        var combined = VeiledVoiceRouting.routingSnapshot();
        var snapshot = combined.match();
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        UUID speaker = sender == null ? null : sender.getPlayer().getUuid();
        UUID listener = receiver == null ? null : receiver.getPlayer().getUuid();

        if (speaker != null && VoiceModerationBridge.snapshot().muted(speaker)) {
            event.cancel(); VoiceTelemetry.count(VoiceTelemetry.Decision.MUTED, false); return;
        }

        // Ordinary observers never transmit, regardless of packet source.
        if (speaker != null && snapshot.ordinaryObservers().contains(speaker)) {
            event.cancel();
            VoiceTelemetry.count(VoiceTelemetry.Decision.NON_TRANSMITTING, false);
            return;
        }

        var roomDecision = combined.room().route(speaker, listener,
            SoundPacketEvent.SOURCE_GROUP.equals(event.getSource()) ? "group" : "other",
            sender == null || sender.getGroup() == null ? null : sender.getGroup().getId(),
            receiver == null || receiver.getGroup() == null ? null : receiver.getGroup().getId());
        if (roomDecision != RoomVoiceRoutingSnapshot.Decision.DELEGATE) {
            if (roomDecision == RoomVoiceRoutingSnapshot.Decision.DENY) event.cancel();
            VoiceTelemetry.count(roomDecision == RoomVoiceRoutingSnapshot.Decision.DENY
                ? VoiceTelemetry.Decision.ROOM_DENY : VoiceTelemetry.Decision.ROOM_ALLOW, false);
            return;
        }

        boolean speakerInMatch = speaker != null && snapshot.associatedWithMatch(speaker);
        boolean listenerInMatch = listener != null && snapshot.associatedWithMatch(listener);
        // Missing attribution must not bypass match protection.
        if (speaker == null || listener == null) {
            if (speakerInMatch || listenerInMatch) event.cancel();
            VoiceTelemetry.count(speakerInMatch || listenerInMatch ? VoiceTelemetry.Decision.MISSING_ENDPOINT_DENY
                : VoiceTelemetry.Decision.MISSING_ENDPOINT_ALLOW, false);
            return;
        }

        String source = event.getSource();
        if (SoundPacketEvent.SOURCE_PROXIMITY.equals(source)) {
            if (!speakerInMatch && !listenerInMatch) {
                VoiceTelemetry.count(VoiceTelemetry.Decision.PROXIMITY_ALLOW, false); return;
            }
            boolean allowed = snapshot.canTransmit(speaker, listener);
            VeiledVoiceRouting.recordProximity(packetKind, allowed);
            VoiceTelemetry.count(allowed ? VoiceTelemetry.Decision.PROXIMITY_ALLOW : VoiceTelemetry.Decision.PROXIMITY_DENY, false);
            if (!allowed) event.cancel();
            return;
        }
        if (SoundPacketEvent.SOURCE_GROUP.equals(source) || SoundPacketEvent.SOURCE_SPECTATOR.equals(source)) {
            VoiceTelemetry.count(speakerInMatch || listenerInMatch ? VoiceTelemetry.Decision.NON_PROXIMITY_DENY
                : VoiceTelemetry.Decision.NON_PROXIMITY_ALLOW, false);
            if (speakerInMatch || listenerInMatch) {
                VeiledVoiceRouting.recordBypassCancellation();
                event.cancel();
            }
            return;
        }
        // Unknown sources, including plugin audio, must not bypass match acoustics.
        VoiceTelemetry.count(speakerInMatch || listenerInMatch ? VoiceTelemetry.Decision.NON_PROXIMITY_DENY
            : VoiceTelemetry.Decision.NON_PROXIMITY_ALLOW, false);
        if (speakerInMatch || listenerInMatch) {
            VeiledVoiceRouting.recordUnhandledMatchSource(source);
            event.cancel();
        }
    }

    enum VoicePacketKind { ENTITY, LOCATIONAL, STATIC }
}
