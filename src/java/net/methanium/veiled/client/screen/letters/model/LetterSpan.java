package net.methanium.veiled.client.screen.letters.model;

import net.minecraft.network.chat.Component;

public record LetterSpan(Component text, LetterAction action) {
    public static LetterSpan text(Component text) { return new LetterSpan(text, null); }
}
