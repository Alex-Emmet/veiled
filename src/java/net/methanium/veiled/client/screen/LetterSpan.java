package net.methanium.veiled.client.screen;

import net.minecraft.network.chat.Component;

record LetterSpan(Component text, LetterAction action) {
    static LetterSpan text(Component text) { return new LetterSpan(text, null); }
}
