package net.methanium.veiled.client.hud;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.minecraft.network.chat.Component;

public sealed interface NoticeContent {
    record Popup(Component text) implements NoticeContent {}
    record Splash(Component title, Component subtitle, MatchPhase originPhase) implements NoticeContent {}
}
