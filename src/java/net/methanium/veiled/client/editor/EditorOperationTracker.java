package net.methanium.veiled.client.editor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.methanium.veiled.network.payload.cartography.CartographyEditorAckPayload;
import net.methanium.veiled.network.view.cartography.MapEditorView;

public final class EditorOperationTracker {
    public record Ticket(UUID sessionId, UUID operationId, long baseRevision) {}
    public enum Status { PENDING, ACCEPTED, REJECTED }

    private record Operation(Ticket ticket, Status status, long acceptedRevision) {}
    private final Map<UUID, Operation> operations = new LinkedHashMap<>();

    public Ticket track(UUID sessionId, UUID operationId, long baseRevision) {
        var ticket = new Ticket(sessionId, operationId, baseRevision);
        operations.put(operationId, new Operation(ticket, Status.PENDING, -1));
        if (operations.size() > 64) operations.remove(operations.keySet().iterator().next());
        return ticket;
    }

    public Ticket acknowledge(CartographyEditorAckPayload ack) {
        var operation = operations.get(ack.operationId());
        if (operation == null || operation.status() != Status.PENDING || operation.acceptedRevision() >= 0
                || !operation.ticket().sessionId().equals(ack.sessionId())
                || operation.ticket().baseRevision() != ack.requestedRevision()
                || ack.accepted() && ack.acceptedRevision() < ack.requestedRevision()) return null;

        var status = ack.accepted() ? Status.PENDING : Status.REJECTED;
        operations.put(ack.operationId(), new Operation(operation.ticket(), status, ack.accepted() ? ack.acceptedRevision() : -1));
        return operation.ticket();
    }

    public Status status(Ticket ticket, MapEditorView view, Predicate<MapEditorView> visible) {
        if (ticket == null) return null;
        var operation = operations.get(ticket.operationId());
        if (operation == null || !operation.ticket().equals(ticket)) return null;
        if (operation.status() == Status.PENDING && operation.acceptedRevision() >= 0 && view != null
                && view.sessionId().equals(ticket.sessionId())
                && view.draftRevision() >= operation.acceptedRevision() && visible.test(view)) {
            operation = new Operation(ticket, Status.ACCEPTED, operation.acceptedRevision());
            operations.put(ticket.operationId(), operation);
        }
        return operation.status();
    }

    public void clear() {
        operations.clear();
    }
}
