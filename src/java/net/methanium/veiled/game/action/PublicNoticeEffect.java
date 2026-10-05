package net.methanium.veiled.game.action;

public record PublicNoticeEffect(String titleTranslationKey, String subtitleTranslationKey, String argument) {
    public PublicNoticeEffect(String titleTranslationKey, String subtitleTranslationKey) {
        this(titleTranslationKey, subtitleTranslationKey, "");
    }
}
