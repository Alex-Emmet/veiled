package net.methanium.veiled.game.knowledge.presentation;

public record ActionPresentation(String id, String publicSentenceKey) {
    public ActionPresentation(String id) { this(id, ""); }
}
