package net.methanium.veiled.game.items.item.transaction;

public final class ItemCommitFailureException extends RuntimeException {
    public ItemCommitFailureException(Throwable cause) {
        super("Item commit failed; item store is faulted", cause);
    }
}
