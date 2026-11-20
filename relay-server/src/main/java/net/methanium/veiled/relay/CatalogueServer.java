package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.group.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.*;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;
import io.netty.util.concurrent.GlobalEventExecutor;
import io.netty.util.AttributeKey;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.catalogue.*;

public final class CatalogueServer implements ManagedService {
    private record Timing(CatalogueObservations observations, CatalogueObservations.Route route, long started) { }
    private static final AttributeKey<Timing> TIMING = AttributeKey.valueOf("veiled_catalogue_timing");
    private static final AttributeKey<Boolean> RESPONSE_STARTED=AttributeKey.valueOf("response_started");
    private final EventLoopGroup accept = new NioEventLoopGroup(1);
    private final EventLoopGroup io = new NioEventLoopGroup(2);
    private final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private final ThreadPoolExecutor content;
    private final CatalogueObservations observations;
    private final Semaphore connections;
    private final Channel listener;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final CompletableFuture<Void> termination=new CompletableFuture<>();
    private volatile java.util.function.BooleanSupplier serviceReady=this::ready;
    private volatile java.util.function.Supplier<java.util.Map<String,Object>> serviceDetails=java.util.Map::of;
    public void serviceReady(java.util.function.BooleanSupplier ready) { serviceReady=ready; }
    public void serviceDetails(java.util.function.Supplier<java.util.Map<String,Object>> details) { serviceDetails=details; }

    public CatalogueServer(RelayConfiguration config) throws Exception { this(config, CatalogueObservations.NONE); }

    CatalogueServer(RelayConfiguration config, CatalogueObservations observations) throws Exception {
        this.observations = observations;
        content = new ThreadPoolExecutor(config.contentWorkers(), config.contentWorkers(), 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(config.contentQueue()), Thread.ofPlatform().name("relay-content-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        connections = new Semaphore(config.contentWorkers() + config.contentQueue());
        try {
            var store = new CatalogueStore(config.catalogueRoot());
            store.releases(); store.families();
            listener = new ServerBootstrap().group(accept, io).channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(32 * 1024, 128 * 1024))
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) {
                        if (!connections.tryAcquire()) { channel.close(); return; }
                        channels.add(channel);
                        channel.closeFuture().addListener(ignored -> connections.release());
                        channel.pipeline().addLast(new ReadTimeoutHandler(30), new WriteTimeoutHandler(30),
                            new HttpServerCodec(4096, 8192, 8192), new HttpObjectAggregator(1024), new Handler(store));
                    }
                }).bind(config.bindAddress(), config.port()).sync().channel();
            channels.add(listener);
            listener.closeFuture().addListener(ignored -> { if (!closed.get()) termination.completeExceptionally(new IllegalStateException("Catalogue listener stopped")); });
        } catch (Exception failure) {
            close();
            throw failure;
        }
    }

    public void await() throws InterruptedException { listener.closeFuture().sync(); }

    private final class Handler extends SimpleChannelInboundHandler<FullHttpRequest> {
        private final CatalogueStore store;
        private boolean requested;
        Handler(CatalogueStore store) { this.store = store; }

        @Override protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            var route = CatalogueObservations.classify(request.uri());
            if (requested || !request.decoderResult().isSuccess() || request.method() != HttpMethod.GET || request.content().isReadable()) {
                observations.completed(route, 400, 0, 0, false);
                ctx.close();
                return;
            }
            requested = true;
            ctx.channel().attr(TIMING).set(new Timing(observations, route, System.nanoTime()));
            boolean management=request.uri().equals("/ready");
            if (management) {
                if (!(ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress address) || !address.getAddress().isLoopbackAddress()) { reply(ctx,HttpResponseStatus.NOT_FOUND,new byte[0],"text/plain"); return; }
            }
            ctx.pipeline().remove(ReadTimeoutHandler.class);
            String uri = request.uri();
            String etag = request.headers().get(HttpHeaderNames.IF_NONE_MATCH);
            ctx.channel().config().setAutoRead(false);
            try {
                content.execute(() -> {
                    try { if (management) serveReadiness(ctx,store); else serve(ctx, store, uri, etag); }
                    catch (IllegalArgumentException failure) { if (!Boolean.TRUE.equals(ctx.channel().attr(RESPONSE_STARTED).get())) reply(ctx,HttpResponseStatus.BAD_REQUEST,"invalid_request".getBytes(StandardCharsets.UTF_8),"text/plain"); else ctx.close(); }
                    catch (Exception failure) {
                        if (!(failure instanceof java.nio.channels.ClosedChannelException || failure instanceof java.net.SocketException
                                || failure instanceof io.netty.handler.timeout.TimeoutException || failure instanceof InterruptedException))
                            observations.failed(route, failure);
                        if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                        System.err.println("Catalogue request failed: "+failure.getClass().getSimpleName());
                        if (!Boolean.TRUE.equals(ctx.channel().attr(RESPONSE_STARTED).get()))
                            reply(ctx,HttpResponseStatus.INTERNAL_SERVER_ERROR,"catalogue_unavailable".getBytes(StandardCharsets.UTF_8),"text/plain");
                        else {
                            record(ctx, 200, 0, false);
                            ctx.close();
                        }
                    }
                });
            } catch (RejectedExecutionException overloaded) {
                observations.rejected(route);
                reply(ctx, HttpResponseStatus.SERVICE_UNAVAILABLE, new byte[0], "text/plain");
            }
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable failure) {
            record(ctx, 0, 0, false);
            ctx.close();
        }
    }

    private void serveReadiness(ChannelHandlerContext ctx,CatalogueStore store) {
        try { store.releases(); store.families(); }
        catch (Exception failure) { termination.completeExceptionally(new IllegalStateException("Active catalogue snapshot is unreadable",failure)); }
        boolean ready=serviceReady.getAsBoolean();
        var details=new java.util.LinkedHashMap<String,Object>(serviceDetails.get()); details.put("ready",ready);
        byte[] body=StrictJson.GSON.toJson(details).getBytes(StandardCharsets.UTF_8);
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        var response=new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,ready?HttpResponseStatus.OK:HttpResponseStatus.SERVICE_UNAVAILABLE,Unpooled.wrappedBuffer(body));
        response.headers().set(HttpHeaderNames.CACHE_CONTROL,"no-store").set(HttpHeaderNames.CONTENT_TYPE,"application/json").set(HttpHeaderNames.CONTENT_LENGTH,body.length).set(HttpHeaderNames.CONNECTION,"close");
        sendFinal(ctx, response, ready ? 200 : 503, body.length);
    }

    private static void serve(ChannelHandlerContext ctx, CatalogueStore store, String uri, String suppliedEtag) throws Exception {
        var query = new QueryStringDecoder(uri);
        if(query.path().equals("/v3/map-families") && query.parameters().isEmpty()) {
            reply(ctx,HttpResponseStatus.OK,StrictJson.GSON.toJson(MapFamilyJson.encode(store.families())).getBytes(StandardCharsets.UTF_8),"application/json");return;
        }
        if (query.path().equals("/v1/maps") || query.path().equals("/v2/maps")) {
            if (!query.parameters().isEmpty()) {
                // Profiles are explicit full compatibility records, not display mod versions.
                if (!query.parameters().keySet().equals(java.util.Set.of("compatibility"))
                        || query.parameters().get("compatibility").size() != 1) {
                    reply(ctx, HttpResponseStatus.BAD_REQUEST, new byte[0], "text/plain");
                    return;
                }
            }
            var releases = store.releases();
            if (query.path().equals("/v1/maps")) releases = releases.stream().filter(release -> release.wireVersion() == 1).toList();
            if (query.parameters().containsKey("compatibility")) {
                String expected = query.parameters().get("compatibility").getFirst();
                releases = releases.stream().filter(release -> StrictJson.GSON.toJson(release.compatibility()).equals(expected)).toList();
            }
            var response = new com.google.gson.JsonArray();
            for (var release : releases) response.add(VersionedCatalogueJson.releaseJson(release));
            reply(ctx, HttpResponseStatus.OK, StrictJson.GSON.toJson(response).getBytes(StandardCharsets.UTF_8), "application/json");
            return;
        }
        String[] parts = query.path().split("/", -1);
        if (parts.length != 4 || !java.util.Set.of("v1", "v2").contains(parts[1]) || !query.parameters().isEmpty()
                || parts[1].equals("v1") && parts[2].equals("map-media")) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            return;
        }
        Path file;
        try { file = store.object(parts[2], parts[3]); }
        catch (IllegalArgumentException invalid) { reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain"); return; }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            return;
        }
        if (parts[1].equals("v1") && parts[2].equals("map-releases")
                && VersionedCatalogueJson.decodeRelease(StrictJson.read(file, 128 * 1024)).wireVersion() != 1) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain"); return;
        }
        String digest = parts[2].equals("map-releases") ? PackageHashes.sha256(file) : parts[3];
        String etag = "\"" + digest + "\"";
        if (etag.equals(suppliedEtag)) {
            reply(ctx, HttpResponseStatus.NOT_MODIFIED, new byte[0], "application/octet-stream");
            return;
        }
        var headers = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        headers.headers().set(HttpHeaderNames.CONTENT_LENGTH, Files.size(file));
        headers.headers().set(HttpHeaderNames.CONTENT_TYPE, parts[2].equals("map-releases") ? "application/json" : "application/octet-stream");
        headers.headers().set(HttpHeaderNames.ETAG, etag);
        headers.headers().set(HttpHeaderNames.CACHE_CONTROL, "public, max-age=31536000, immutable");
        headers.headers().set(HttpHeaderNames.CONNECTION, "close");
        ctx.writeAndFlush(headers).sync();
        long written = 0;
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            // One outstanding chunk per content worker bounds queued download memory.
            while ((read = input.read(buffer)) != -1) {
                if (!ctx.channel().isActive()) {
                    record(ctx, 200, written, false);
                    return;
                }
                ctx.writeAndFlush(new DefaultHttpContent(Unpooled.copiedBuffer(buffer, 0, read))).sync();
                written += read;
            }
        } catch (Exception failure) {
            record(ctx, 200, written, false);
            throw failure;
        }
        sendFinal(ctx, LastHttpContent.EMPTY_LAST_CONTENT, 200, written);
    }

    private static void reply(ChannelHandlerContext ctx, HttpResponseStatus status, byte[] bytes, String type) {
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length).set(HttpHeaderNames.CONTENT_TYPE, type)
            .set(HttpHeaderNames.CONNECTION, "close");
        sendFinal(ctx, response, status.code(), bytes.length);
    }

    private static void sendFinal(ChannelHandlerContext ctx, Object payload, int status, long bytes) {
        ctx.writeAndFlush(payload).addListener(completed -> record(ctx, status,
            completed.isSuccess() || payload == LastHttpContent.EMPTY_LAST_CONTENT ? bytes : 0, completed.isSuccess()))
            .addListener(ChannelFutureListener.CLOSE);
    }

    private static void record(ChannelHandlerContext ctx, int status, long bytes, boolean written) {
        var timing = ctx.channel().attr(TIMING).getAndSet(null);
        if (timing != null) timing.observations().completed(timing.route(), status, System.nanoTime() - timing.started(), bytes, written);
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        channels.close().awaitUninterruptibly();
        accept.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
        io.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
        content.shutdownNow();
        termination.complete(null);
    }
    @Override public void awaitLocalStop() throws InterruptedException { ManagedService.awaitTermination(content); }

    @Override public CompletionStage<Void> termination() { return termination; }
    @Override public boolean ready() { return !closed.get() && !termination.isDone() && listener!=null && listener.isActive(); }
}
