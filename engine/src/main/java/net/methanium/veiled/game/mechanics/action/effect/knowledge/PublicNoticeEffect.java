package net.methanium.veiled.game.mechanics.action.effect.knowledge;

public record PublicNoticeEffect(String titleTranslationKey, String subtitleTranslationKey, String argument) {
    public PublicNoticeEffect(String titleTranslationKey, String subtitleTranslationKey) {
        this(titleTranslationKey, subtitleTranslationKey, "");
    }
}
