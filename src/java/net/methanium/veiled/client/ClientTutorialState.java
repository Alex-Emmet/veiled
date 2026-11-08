package net.methanium.veiled.client;

import java.util.*;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;

public final class ClientTutorialState {
    private static TutorialNoticePayload current;
    private static final Set<UUID> heard = new HashSet<>();
    private static SimpleSoundInstance cue;
    private ClientTutorialState() {}
    public static void receive(TutorialNoticePayload next) {
        if (!ClientSpatialState.matches(new SpatialContextId(next.contextId()), next.contextSequence())) return;
        if (current != null) {
            if (next.runRevision() < current.runRevision()) return;
            if (next.runRevision() == current.runRevision() && !next.runId().equals(current.runId())) return;
            if (next.runId().equals(current.runId()) && next.objectiveRevision() < current.objectiveRevision()) return;
        }
        boolean newRun = current == null || !current.runId().equals(next.runId());
        if (newRun) heard.clear();
        if (next.equals(current)) return;
        stopCue();
        current = next;
        net.methanium.veiled.client.hud.ClientUiState.clearInstructions();
        if (next.clear()) return;
        Object[] arguments = next.arguments().stream().map(value -> value.equals("$open_book")
            ? VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage() : value).toArray();
        net.methanium.veiled.client.hud.ClientUiState.instruction(next.eventId().toString(), Component.translatable(next.titleKey(), arguments),
            Component.translatable(next.textKey(), arguments), next.lifetimeTicks());
        if (!next.soundId().isBlank() && heard.size() < 4096 && heard.add(next.eventId())) {
            var sound = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.get(net.minecraft.resources.Identifier.parse(next.soundId()));
            if (sound.isPresent()) {
                cue = SimpleSoundInstance.forUI(sound.get(), 1.0F);
                Minecraft.getInstance().getSoundManager().play(cue);
            }
        }
    }
    public static void observedScreen(String screenId) {
        if (current == null || current.clear()) return;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new TutorialScreenObservedPayload(current.contextId(),
            current.contextSequence(), current.runId(), current.objectiveId(), current.objectiveRevision(), screenId));
    }
    private static void stopCue() {
        if (cue != null) Minecraft.getInstance().getSoundManager().stop(cue);
        cue = null;
    }
    public static void clear() { stopCue(); current = null; heard.clear(); net.methanium.veiled.client.hud.ClientUiState.clearInstructions(); }
}
