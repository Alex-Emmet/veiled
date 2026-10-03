package net.methanium.veiled.voice;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.VoiceDistanceEvent;
import net.methanium.veiled.acoustic.AcousticConstants;

public final class VeiledVoicechatPlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() { return "veiled"; }

    @Override
    public void registerEvents(EventRegistration registration) {
        VeiledVoiceRouting.markPluginRegistered();
        registration.registerEvent(VoiceDistanceEvent.class, this::onVoiceDistance);
        /*
         * SVC 2.6.24+26.3: ordinary PlayerSoundPacket -> EntitySoundPacketEvent;
         * LocationSoundPacket -> LocationalSoundPacketEvent.
         * Keep this registration contract covered by VeiledVoicechatPluginTest when updating SVC.
         */
        registration.registerEvent(EntitySoundPacketEvent.class, this::onEntitySound);
        registration.registerEvent(LocationalSoundPacketEvent.class, this::onLocationalSound);
        registration.registerEvent(StaticSoundPacketEvent.class, this::onStaticSound);
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();
        if (sender != null && VeiledVoiceRouting.snapshot().participants().contains(sender.getPlayer().getUuid()))
            event.setDistance(AcousticConstants.MAX_HEARING_COST);
    }

    private void onEntitySound(EntitySoundPacketEvent event) { filterSound(event, VoicePacketKind.ENTITY); }
    private void onLocationalSound(LocationalSoundPacketEvent event) { filterSound(event, VoicePacketKind.LOCATIONAL); }
    private void onStaticSound(StaticSoundPacketEvent event) { filterSound(event, VoicePacketKind.STATIC); }

    private void filterSound(SoundPacketEvent<?> event, VoicePacketKind packetKind) {
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        if (sender == null || receiver == null) return;
        var speaker = sender.getPlayer().getUuid();
        var listener = receiver.getPlayer().getUuid();
        var snapshot = VeiledVoiceRouting.snapshot();
        boolean speakerInMatch = snapshot.participants().contains(speaker);
        boolean listenerInMatch = snapshot.participants().contains(listener);
        String source = event.getSource();
        if (SoundPacketEvent.SOURCE_PROXIMITY.equals(source)) {
            if (!speakerInMatch && !listenerInMatch) return;
            boolean allowed = speakerInMatch && listenerInMatch && snapshot.canHear(speaker, listener);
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
        // Plugin-produced audio may be unrelated to speech. Leave it intact and expose its source.
        if (speakerInMatch || listenerInMatch) VeiledVoiceRouting.recordUnhandledMatchSource(source);
    }

    enum VoicePacketKind { ENTITY, LOCATIONAL, STATIC }
}
