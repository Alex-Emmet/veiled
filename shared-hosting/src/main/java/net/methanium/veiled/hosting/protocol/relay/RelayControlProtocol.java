package net.methanium.veiled.hosting.protocol.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;

import java.io.*;
import java.util.*;

/** Correlation belongs to the control envelope, never to the game attachment stream. */
public final class RelayControlProtocol {
    public static final int MAX_BODY = HostingProtocol.MAX_FRAME - 128;
    public static final long MAX_RETRY_MILLIS = 60_000;

    private RelayControlProtocol() {}

    public record Request(UUID requestId, UUID operationId, int operation, long ledgerEpoch, byte[] body) {
        public Request(UUID requestId, UUID operationId, int operation, byte[] body) {
            this(requestId, operationId, operation, 0, body);
        }

        public Request {
            Objects.requireNonNull(requestId); Objects.requireNonNull(operationId);
            requireOperation(operation);
            if (ledgerEpoch < 0 || body.length > MAX_BODY) throw new IllegalArgumentException("Control body limit");
            body = body.clone();
        }
        @Override public byte[] body() { return body.clone(); }
        public RelayFrame frame() { return new RelayFrame(operation, body); }
    }

    public record Response(UUID requestId, UUID operationId, int operation, int kind, long ledgerEpoch,
            byte[] body, String rejection, long retryAfterMillis) {
        public Response(UUID requestId, UUID operationId, int operation, int kind,
                byte[] body, String rejection, long retryAfterMillis) {
            this(requestId, operationId, operation, kind, 0, body, rejection, retryAfterMillis);
        }

        public Response {
            Objects.requireNonNull(requestId); Objects.requireNonNull(operationId);
            requireOperation(operation);
            if (ledgerEpoch < 0 || body.length > MAX_BODY || retryAfterMillis < 0 || retryAfterMillis > MAX_RETRY_MILLIS)
                throw new IllegalArgumentException("Control response limit");
            if (rejection != null && !Set.of("rate_limited", "unavailable", "operation_reused", "refresh_required", "stale_ledger_epoch", "ledger_epoch_exhausted").contains(rejection))
                throw new IllegalArgumentException("Unknown relay rejection");
            if (rejection == null && (kind != responseKind(operation) || retryAfterMillis != 0)
                    || rejection != null && (kind != RelayMessages.REJECT || body.length != 0))
                throw new IllegalArgumentException("Invalid control response");
            body = body.clone();
        }
        @Override public byte[] body() { return body.clone(); }
        public Response forRequest(Request request) {
            return new Response(request.requestId(), request.operationId(), request.operation(), kind, request.ledgerEpoch(), body, rejection, retryAfterMillis);
        }
    }

    public static int responseKind(int operation) {
        return switch (operation) {
            case RelayMessages.RESERVE, RelayMessages.CREATE -> RelayMessages.CREATED;
            case RelayMessages.LOOKUP -> RelayMessages.FOUND;
            case RelayMessages.JOIN -> RelayMessages.GRANTED;
            case RelayMessages.REGENERATE -> RelayMessages.CODE;
            case RelayMessages.LOCK -> RelayMessages.LOCKED;
            case RelayMessages.UPDATE_ROOM_MAP -> RelayMessages.ROOM_MAP_UPDATED;
            case RelayMessages.REFRESH_CONTROL -> RelayMessages.CONTROL_REFRESHED;
            default -> throw new IllegalArgumentException("Unknown control operation");
        };
    }

    private static void requireOperation(int operation) { responseKind(operation); }

    public static byte[] encodeRequest(Request request) throws IOException {
        return HostingProtocol.encode(out -> {
            HostingProtocol.uuid(out, request.requestId()); HostingProtocol.uuid(out, request.operationId());
            out.writeByte(request.operation()); out.writeLong(request.ledgerEpoch()); bytes(out, request.body());
        });
    }

    public static Request decodeRequest(RelayFrame frame) throws IOException {
        if (frame.kind() != RelayMessages.CONTROL_REQUEST) throw new IOException("Expected control request");
        try (var in = frame.input()) {
            var result = new Request(HostingProtocol.uuid(in), HostingProtocol.uuid(in), in.readUnsignedByte(), in.readLong(), bytes(in));
            HostingProtocol.end(in); return result;
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid control request", invalid); }
    }

    public static RelayFrame encodeResponse(Response response) throws IOException {
        int kind = response.rejection() == null ? RelayMessages.CONTROL_RESPONSE : RelayMessages.REJECT;
        return new RelayFrame(kind, HostingProtocol.encode(out -> {
            HostingProtocol.uuid(out, response.requestId()); HostingProtocol.uuid(out, response.operationId());
            out.writeByte(response.operation()); out.writeByte(response.kind()); out.writeLong(response.ledgerEpoch());
            if (response.rejection() == null) bytes(out, response.body());
            else { HostingProtocol.text(out, response.rejection(), 64); out.writeLong(response.retryAfterMillis()); }
        }));
    }

    public static Response decodeResponse(RelayFrame frame) throws IOException {
        if (frame.kind() != RelayMessages.CONTROL_RESPONSE && frame.kind() != RelayMessages.REJECT)
            throw new IOException("Expected control response");
        try (var in = frame.input()) {
            UUID request = HostingProtocol.uuid(in), operation = HostingProtocol.uuid(in);
            int command = in.readUnsignedByte(), kind = in.readUnsignedByte();
            long epoch = in.readLong();
            var result = frame.kind() == RelayMessages.REJECT
                ? new Response(request, operation, command, kind, epoch, new byte[0], HostingProtocol.text(in, 64), in.readLong())
                : new Response(request, operation, command, kind, epoch, bytes(in), null, 0);
            HostingProtocol.end(in); return result;
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid control response", invalid); }
    }

    private static void bytes(DataOutput out, byte[] body) throws IOException { out.writeInt(body.length); out.write(body); }
    private static byte[] bytes(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_BODY || length > in.available()) throw new IOException("Control body limit");
        return in.readNBytes(length);
    }
}
