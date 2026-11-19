package net.methanium.veiled.game.knowledge.presentation;

/** A public statement retained independently of its underlying effect. */
public record PublicDeclaration(long sequence, int round, String titleTranslationKey,
        String subtitleTranslationKey, String argument) {}
