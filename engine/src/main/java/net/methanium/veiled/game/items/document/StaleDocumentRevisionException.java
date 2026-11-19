package net.methanium.veiled.game.items.document;

public final class StaleDocumentRevisionException extends IllegalStateException {
    public StaleDocumentRevisionException() { super("Stale document revision"); }
}
