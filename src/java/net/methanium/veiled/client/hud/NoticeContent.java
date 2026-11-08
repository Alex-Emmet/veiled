package net.methanium.veiled.client.hud;

import net.methanium.veiled.game.MatchPhase;
import net.minecraft.network.chat.Component;

public sealed interface NoticeContent {
    record Instruction(Component title, Component subtitle) implements NoticeContent {}
    record Popup(Component text) implements NoticeContent {}
    record Splash(Component title, Component subtitle, MatchPhase originPhase) implements NoticeContent {}
}
