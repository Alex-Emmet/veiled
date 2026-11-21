package net.methanium.veiled.hosting.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.relay.RelayRejectedException;

import java.io.*;
import java.net.*;
import java.util.UUID;
import java.util.concurrent.*;
import net.methanium.veiled.hosting.protocol.*;
import org.junit.jupiter.api.Test;
import static net.methanium.veiled.hosting.protocol.relay.RelayMessages.*;
import static org.junit.jupiter.api.Assertions.*;

class RelayControlTest {
    @Test void lateResponseCannotSatisfyNextRequest() throws Exception {
        try (var listener=new ServerSocket(0); var worker=Executors.newVirtualThreadPerTaskExecutor()) {
            var server=worker.submit(() -> {
                try (var socket=listener.accept()) {
                    var first=nextRequest(socket);
                    var second=nextRequest(socket);
                    respond(socket,first,new byte[]{1});
                    respond(socket,second,new byte[]{2});
                }
                return null;
            });
            try (var client=new RelayControl("localhost",listener.getLocalPort(),frame -> fail("Unexpected event"),() -> {})) {
                assertThrows(SocketTimeoutException.class,() -> client.request(LOOKUP,FOUND,out -> {}));
                assertArrayEquals(new byte[]{2},client.request(LOOKUP,FOUND,out -> {}).body());
            }
            server.get(5,TimeUnit.SECONDS);
        }
    }

    @Test void semanticRejectionKeepsControlUsable() throws Exception {
        try (var listener=new ServerSocket(0); var worker=Executors.newVirtualThreadPerTaskExecutor()) {
            var server=worker.submit(() -> {
                try (var socket=listener.accept()) {
                    var first=nextRequest(socket);
                    var rejection=new RelayControlProtocol.Response(first.requestId(),first.operationId(),first.operation(),REJECT,
                        new byte[0],"rate_limited",1500);
                    var frame=RelayControlProtocol.encodeResponse(rejection);
                    HostingProtocol.writeFrame(socket.getOutputStream(),frame.kind(),frame.body());
                    respond(socket,nextRequest(socket),new byte[]{3});
                }
                return null;
            });
            try (var client=new RelayControl("localhost",listener.getLocalPort(),frame -> fail("Unexpected event"),() -> {})) {
                UUID operation=UUID.randomUUID();
                var failure=assertThrows(RelayRejectedException.class,() -> client.request(operation,LOOKUP,FOUND,out -> {}));
                assertEquals(operation,failure.operationId());
                assertEquals(1500,failure.retryAfterMillis());
                assertFalse(client.isClosed());
                assertArrayEquals(new byte[]{3},client.request(LOOKUP,FOUND,out -> {}).body());
            }
            server.get(5,TimeUnit.SECONDS);
        }
    }

    @Test void droppedRefreshReplyReusesIdentityAndResubmitsTheUnadmittedMutation() throws Exception {
        try (var listener = new ServerSocket(0); var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var heartbeat = new java.util.concurrent.atomic.AtomicBoolean();
            var server = worker.submit(() -> {
                try (var socket = listener.accept()) {
                    var first = nextRequest(socket);
                    var rejection = new RelayControlProtocol.Response(first.requestId(), first.operationId(), first.operation(),
                        REJECT, first.ledgerEpoch(), new byte[0], "refresh_required", 0);
                    var frame = RelayControlProtocol.encodeResponse(rejection);
                    HostingProtocol.writeFrame(socket.getOutputStream(), frame.kind(), frame.body());
                    var refresh = nextRequest(socket);
                    assertEquals(REFRESH_CONTROL, refresh.operation());
                    var retry = nextRequest(socket, heartbeat);
                    assertEquals(REFRESH_CONTROL, retry.operation());
                    assertEquals(refresh.operationId(), retry.operationId());
                    assertNotEquals(refresh.requestId(), retry.requestId());
                    assertEquals(refresh.ledgerEpoch(), retry.ledgerEpoch());
                    respond(socket, retry, HostingProtocol.encode(out -> out.writeLong(1)));
                    var resumed = nextRequest(socket);
                    assertEquals(1, resumed.ledgerEpoch());
                    assertEquals(first.operationId(), resumed.operationId());
                    assertArrayEquals(first.body(), resumed.body());
                    respond(socket, resumed, new byte[]{7});
                }
                return null;
            });
            try (var client = new RelayControl("localhost", listener.getLocalPort(), frame -> fail("Unexpected event"), () -> {})) {
                assertArrayEquals(new byte[]{7}, client.request(REGENERATE, CODE, out -> out.writeInt(42)).body());
                assertEquals(RelayControl.OperationHealth.HEALTHY, client.operationHealth());
            }
            server.get(5, TimeUnit.SECONDS);
            assertTrue(heartbeat.get(), "Heartbeat stopped while waiting for refresh");
        }
    }

    private static RelayControlProtocol.Request nextRequest(Socket socket) throws IOException {
        return nextRequest(socket, new java.util.concurrent.atomic.AtomicBoolean());
    }

    private static RelayControlProtocol.Request nextRequest(Socket socket, java.util.concurrent.atomic.AtomicBoolean heartbeat) throws IOException {
        while (true) {
            var frame=HostingProtocol.readFrame(socket.getInputStream());
            if (frame.kind() == HEARTBEAT) {
                heartbeat.set(true);
                HostingProtocol.writeFrame(socket.getOutputStream(), HEARTBEAT, new byte[0]);
                continue;
            }
            return RelayControlProtocol.decodeRequest(frame);
        }
    }
    private static void respond(Socket socket,RelayControlProtocol.Request request,byte[] body) throws IOException {
        var frame=RelayControlProtocol.encodeResponse(new RelayControlProtocol.Response(request.requestId(),request.operationId(),request.operation(),
            RelayControlProtocol.responseKind(request.operation()),request.ledgerEpoch(),body,null,0));
        HostingProtocol.writeFrame(socket.getOutputStream(),frame.kind(),frame.body());
    }
}
