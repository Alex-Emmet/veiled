package net.methanium.veiled.voice;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.VoiceDistanceEvent;
import net.methanium.veiled.acoustic.AcousticConstants;

public final class VeiledVoicechatPlugin implements VoicechatPlugin {
    @Override
    public String getPluginId() { return "veiled"; }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoiceDistanceEvent.class, this::onVoiceDistance);
        registration.registerEvent(LocationalSoundPacketEvent.class, this::onLocationalSound);
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        var sender = event.getSenderConnection();
        if (sender != null && VeiledVoiceRouting.snapshot().participants().contains(sender.getPlayer().getUuid()))
            event.setDistance(AcousticConstants.MAX_HEARING_COST);
    }

    private void onLocationalSound(LocationalSoundPacketEvent event) {
        if (!SoundPacketEvent.SOURCE_PROXIMITY.equals(event.getSource())) return;
        var sender = event.getSenderConnection();
        var receiver = event.getReceiverConnection();
        if (sender == null || receiver == null) return;
        var speaker = sender.getPlayer().getUuid();
        var listener = receiver.getPlayer().getUuid();
        var snapshot = VeiledVoiceRouting.snapshot();
        boolean speakerInMatch = snapshot.participants().contains(speaker);
        boolean listenerInMatch = snapshot.participants().contains(listener);
        if (!speakerInMatch && !listenerInMatch) return;
        if (!speakerInMatch || !listenerInMatch || !snapshot.canHear(speaker, listener)) event.cancel();
    }
}
