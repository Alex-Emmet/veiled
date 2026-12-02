package net.methanium.veiled.hosting.relay;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.IOWriter;
import net.methanium.veiled.hosting.protocol.relay.RelayControlProtocol;
import net.methanium.veiled.hosting.protocol.relay.RelayFrame;
import net.methanium.veiled.hosting.protocol.relay.RelayMessages;
import net.methanium.veiled.hosting.protocol.relay.RelayRejectedException;

import java.io.*;
import java.net.SocketException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.net.Socket;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.Map;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.hosting.transport.TcpClient;

public final class RelayControl implements AutoCloseable {
    private final Socket socket;
    private record Pending(RelayControlProtocol.Request request, CompletableFuture<RelayControlProtocol.Response> result) {}
    private final ConcurrentMap<UUID, Pending> replies = new ConcurrentHashMap<>();
    private record Retired(UUID operationId, int operation, long epoch) {}
    public enum OperationHealth { HEALTHY, RECONCILING, REFRESH_REQUIRED, REFRESHING, FAILED }
    private volatile OperationHealth operationHealth = OperationHealth.HEALTHY;
    private long ledgerEpoch;
    private Mutation unresolved;

    private record Mutation(long epoch, UUID operationId, int kind, byte[] body) {
        private Mutation { body = body.clone(); }
    }

    @FunctionalInterface
    interface ApplyResult<T> {
        T apply(RelayFrame response) throws IOException;
    }

    public OperationHealth operationHealth() { return operationHealth; }
    private final Map<UUID,Retired> retired=new LinkedHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ArrayBlockingQueue<RelayFrame> outgoing=new ArrayBlockingQueue<>(32);
    private final ExecutorService writer=Executors.newVirtualThreadPerTaskExecutor();
    private final ExecutorService reader = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("Veiled-Relay-Heartbeat").factory());
    public RelayControl(String host, int port, Consumer<RelayFrame> events, Runnable stopped) throws IOException {
        this(host,port,false,new net.methanium.veiled.hosting.transport.OwnedResources(),events,stopped);
    }
    public RelayControl(String host,int port,boolean tls,net.methanium.veiled.hosting.transport.OwnedResources resources,
            Consumer<RelayFrame> events,Runnable stopped) throws IOException {
        socket = TcpClient.connect(host,port,tls,resources); socket.setSoTimeout(30_000);
        writer.execute(() -> {
            try {
                while (!closed.get()) {
                    RelayFrame frame=outgoing.poll(1,TimeUnit.SECONDS);
                    if (frame!=null) HostingProtocol.writeFrame(socket.getOutputStream(),frame.kind(),frame.body());
                }
            } catch (IOException | InterruptedException failure) { /* The reader and writer share one control lifetime. */ }
            finally { close(); }
        });
        reader.execute(() -> {
            try {
                while (!closed.get()) {
                    var frame = HostingProtocol.readFrame(socket.getInputStream());
                    if (frame.kind() == RelayMessages.HEARTBEAT) continue;
                    if (frame.kind() == RelayMessages.OPEN_HOST) events.accept(frame);
                    else {
                        var response = RelayControlProtocol.decodeResponse(frame);
                        var pending = replies.get(response.requestId());
                        // Timed-out requests have no waiter. Their replies cannot satisfy another exchange.
                        if (pending == null) {
                            Retired previous;
                            synchronized (retired) { previous=retired.remove(response.requestId()); }
                            if (previous==null || previous.operation()!=response.operation() || previous.epoch() != response.ledgerEpoch()
                                    || !previous.operationId().equals(response.operationId())) throw new IOException("Unexpected relay response");
                            continue;
                        }
                        if (pending.request().operation() != response.operation() || pending.request().ledgerEpoch() != response.ledgerEpoch()
                                || !pending.request().operationId().equals(response.operationId())) throw new IOException("Relay response mismatch");
                        pending.result().complete(response);
                    }
                }
            } catch (IOException | RuntimeException failure) { /* Closing fails any outstanding request. */ }
            finally { close(); stopped.run(); }
        });
        heartbeat.scheduleAtFixedRate(() -> {
            try { send(RelayMessages.HEARTBEAT,out -> {}); }
            catch (IOException failure) { close(); }
        },10,10,TimeUnit.SECONDS);
    }
    public void send(int kind, IOWriter body) throws IOException {
        byte[] encoded = HostingProtocol.encode(body);
        if (closed.get()) throw new SocketException("Relay control closed");
        if (!outgoing.offer(new RelayFrame(kind,encoded))) { close(); throw new IOException("Relay control queue limit"); }
    }
    public synchronized RelayFrame request(int kind, int response, IOWriter body) throws IOException, InterruptedException {
        return request(UUID.randomUUID(),kind,response,body);
    }
    public synchronized RelayFrame request(UUID operationId, int kind, int response, IOWriter body) throws IOException, InterruptedException {
        return requestAndApply(operationId, kind, response, body, frame -> frame);
    }

    synchronized <T> T requestAndApply(UUID operationId, int kind, int response, IOWriter body,
            ApplyResult<T> apply) throws IOException, InterruptedException {
        if (response != RelayControlProtocol.responseKind(kind) || kind == RelayMessages.REFRESH_CONTROL) {
            throw new IllegalArgumentException("Unexpected response kind");
        }
        byte[] encoded = HostingProtocol.encode(body);
        if (kind == RelayMessages.LOOKUP) {
            return apply.apply(exchange(new Mutation(ledgerEpoch, operationId, kind, encoded)));
        }

        if (unresolved != null && (!unresolved.operationId().equals(operationId) || unresolved.kind() != kind
                || !java.util.Arrays.equals(unresolved.body(), encoded))) {
            throw new IOException("Relay mutation outcome unresolved");
        }
        if (operationHealth == OperationHealth.FAILED) throw new IOException("Relay mutation recovery failed");

        var mutation = unresolved == null ? new Mutation(ledgerEpoch, operationId, kind, encoded) : unresolved;
        try {
            unresolved = mutation;
            RelayFrame result;
            try {
                result = settle(mutation);
            } catch (RelayRejectedException rejected) {
                if (!rejected.code().equals("refresh_required")) throw rejected;

                unresolved = null;
                operationHealth = OperationHealth.REFRESH_REQUIRED;
                refresh();
                unresolved = new Mutation(ledgerEpoch, operationId, kind, encoded);
                result = settle(unresolved);
            }

            try {
                T applied = apply.apply(result);
                unresolved = null;
                operationHealth = OperationHealth.HEALTHY;
                return applied;
            } catch (IOException | RuntimeException mismatch) {
                operationHealth = OperationHealth.FAILED;
                throw mismatch;
            }
        } catch (RelayRejectedException rejected) {
            unresolved = null;
            if (operationHealth != OperationHealth.FAILED) operationHealth = OperationHealth.HEALTHY;
            throw rejected;
        }
    }

    private RelayFrame settle(Mutation mutation) throws IOException, InterruptedException {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return exchange(mutation);
                } catch (java.net.SocketTimeoutException timeout) {
                    if (closed.get()) throw timeout;
                    if (operationHealth == OperationHealth.HEALTHY) operationHealth = OperationHealth.RECONCILING;
                } catch (InterruptedException cancelled) {
                    if (closed.get()) throw cancelled;
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private void refresh() throws IOException, InterruptedException {
        operationHealth = OperationHealth.REFRESHING;
        try {
            var refresh = new Mutation(ledgerEpoch, UUID.randomUUID(), RelayMessages.REFRESH_CONTROL, new byte[0]);
            var response = settle(refresh);
            try (var in = response.input()) {
                long current = in.readLong();
                HostingProtocol.end(in);
                if (ledgerEpoch == Long.MAX_VALUE || current != ledgerEpoch + 1) throw new IOException("Invalid relay ledger epoch");
                ledgerEpoch = current;
            }
            operationHealth = OperationHealth.HEALTHY;
        } catch (IOException | InterruptedException failure) {
            operationHealth = OperationHealth.FAILED;
            throw failure;
        }
    }

    private RelayFrame exchange(Mutation mutation) throws IOException, InterruptedException {
        var request = new RelayControlProtocol.Request(UUID.randomUUID(), mutation.operationId(), mutation.kind(),
            mutation.epoch(), mutation.body());
        var pending = new Pending(request,new CompletableFuture<>());
        replies.put(request.requestId(),pending);
        try {
            send(RelayMessages.CONTROL_REQUEST,out -> out.write(RelayControlProtocol.encodeRequest(request)));
            var result = pending.result().get(12,TimeUnit.SECONDS);
            if (result.rejection()!=null) throw new RelayRejectedException(result.rejection(),result.retryAfterMillis(),mutation.operationId());
            return new RelayFrame(result.kind(),result.body());
        } catch (TimeoutException failure) {
            throw new java.net.SocketTimeoutException("Relay outcome unknown for operation " + mutation.operationId());
        } catch (ExecutionException failure) {
            throw new IOException("Relay control failed",failure.getCause());
        } finally {
            if (!pending.result().isDone() && !closed.get()) {
                synchronized (retired) {
                    retired.put(request.requestId(),new Retired(mutation.operationId(), mutation.kind(), mutation.epoch()));
                    while (retired.size()>64) retired.remove(retired.keySet().iterator().next());
                }
            }
            replies.remove(request.requestId(),pending);
        }
    }
    public boolean isClosed() { return closed.get(); }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        try { socket.close(); } catch (IOException ignored) {}
        replies.values().forEach(pending -> pending.result().completeExceptionally(new SocketException("Relay control closed")));
        replies.clear();
        synchronized (retired) { retired.clear(); }
        outgoing.clear(); reader.shutdownNow(); writer.shutdownNow(); heartbeat.shutdownNow();
    }
}
