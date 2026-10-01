package net.methanium.veiled.game.presentation;

public record ActionPresentation(String id, String publicSentenceKey) {
    public ActionPresentation(String id) { this(id, ""); }
}
