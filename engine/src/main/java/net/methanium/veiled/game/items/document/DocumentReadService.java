package net.methanium.veiled.game.items.document;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.transaction.ItemService;

public final class DocumentReadService {
    public sealed interface Result permits Snapshot, Failure {}

    public record Snapshot(UUID itemId, UUID documentId, long revision, DocumentRecord.Kind kind, String text,
            UUID author, List<UUID> signatures, UUID recipient) implements Result {
        public Snapshot {
            if (revision < 0 || switch (kind) {
                case TORN_PAGE, LETTER, CONTRACT, LAST_WILL -> false;
                default -> true;
            }) {
                throw new IllegalArgumentException("Invalid physical document snapshot");
            }
            signatures = List.copyOf(signatures);
        }
    }

    public enum Failure implements Result { NOT_HELD, NOT_A_DOCUMENT, INVALID_ATTACHMENT }

    private final ItemService items;
    private final DocumentStore documents;

    public DocumentReadService(ItemService items, DocumentStore documents) {
        this.items = items;
        this.documents = documents;
    }

    public Result readHeld(UUID actor, UUID itemId) {
        if (!items.controls(actor, itemId)) return Failure.NOT_HELD;
        var item = items.require(itemId);
        if (!(item.location() instanceof ItemLocation.Held held) || !held.playerId().equals(actor)) return Failure.NOT_HELD;
        var kind = switch (item.kind()) {
            case TORN_PAGE -> DocumentRecord.Kind.TORN_PAGE;
            case LETTER -> DocumentRecord.Kind.LETTER;
            case CONTRACT -> DocumentRecord.Kind.CONTRACT;
            case LAST_WILL -> DocumentRecord.Kind.LAST_WILL;
            default -> null;
        };
        if (kind == null) return Failure.NOT_A_DOCUMENT;
        DocumentRecord document;
        try {
            document = documents.require(documents.documentForItem(itemId));
        } catch (IllegalArgumentException missing) {
            return Failure.INVALID_ATTACHMENT;
        }
        if (document.kind() != kind || document.editable()) return Failure.INVALID_ATTACHMENT;
        return new Snapshot(itemId, document.id(), document.revision(), kind, document.text(),
            document.author(), document.signatures(), document.recipient());
    }
}
