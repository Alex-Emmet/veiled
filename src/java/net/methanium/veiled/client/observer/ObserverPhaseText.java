package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.presentation.MatchPhaseText;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.chat.Component;

public final class ObserverPhaseText {
    private ObserverPhaseText() {}

    public static Component label(PublicMatchView view) {
        return switch (view.phase()) {
            case STARTING -> Component.translatable("hud.veiled.observe.phase.starting");
            case NIGHT_SELECTION -> Component.translatable("hud.veiled.observe.phase.night_selection");
            case NIGHT_RESOLUTION -> Component.translatable("hud.veiled.observe.phase.night_resolution");
            default -> MatchPhaseText.text(view.phase(), view.meeting().state());
        };
    }
}
