package net.methanium.veiled.relay;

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
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.catalogue.*;

public final class CatalogueServer implements AutoCloseable {
    private final EventLoopGroup accept = new NioEventLoopGroup(1);
    private final EventLoopGroup io = new NioEventLoopGroup(2);
    private final ChannelGroup channels = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);
    private final ThreadPoolExecutor content;
    private final Semaphore connections;
    private final Channel listener;
    private final AtomicBoolean closed = new AtomicBoolean();

    public CatalogueServer(RelayConfiguration config) throws Exception {
        content = new ThreadPoolExecutor(config.contentWorkers(), config.contentWorkers(), 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(config.contentQueue()), Thread.ofPlatform().name("relay-content-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        connections = new Semaphore(config.contentWorkers() + config.contentQueue());
        try {
            var store = new CatalogueStore(config.catalogueRoot());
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
            if (requested || !request.decoderResult().isSuccess() || request.method() != HttpMethod.GET || request.content().isReadable()) {
                ctx.close();
                return;
            }
            requested = true;
            ctx.pipeline().remove(ReadTimeoutHandler.class);
            String uri = request.uri();
            String etag = request.headers().get(HttpHeaderNames.IF_NONE_MATCH);
            ctx.channel().config().setAutoRead(false);
            try {
                content.execute(() -> {
                    try { serve(ctx, store, uri, etag); }
                    catch (Exception failure) { ctx.close(); }
                });
            } catch (RejectedExecutionException overloaded) {
                reply(ctx, HttpResponseStatus.SERVICE_UNAVAILABLE, new byte[0], "text/plain");
            }
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable failure) { ctx.close(); }
    }

    private static void serve(ChannelHandlerContext ctx, CatalogueStore store, String uri, String suppliedEtag) throws Exception {
        var query = new QueryStringDecoder(uri);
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
        headers.headers().set(HttpHeaderNames.CONTENT_LENGTH, Files.size(file));
        headers.headers().set(HttpHeaderNames.CONTENT_TYPE, parts[2].equals("map-releases") ? "application/json" : "application/octet-stream");
        headers.headers().set(HttpHeaderNames.ETAG, etag);
        headers.headers().set(HttpHeaderNames.CACHE_CONTROL, "public, max-age=31536000, immutable");
        headers.headers().set(HttpHeaderNames.CONNECTION, "close");
        ctx.writeAndFlush(headers).sync();
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            // One outstanding chunk per content worker bounds queued download memory.
            while ((read = input.read(buffer)) != -1) {
                if (!ctx.channel().isActive()) return;
                ctx.writeAndFlush(new DefaultHttpContent(Unpooled.copiedBuffer(buffer, 0, read))).sync();
            }
        }
        ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT).addListener(ChannelFutureListener.CLOSE);
    }

    private static void reply(ChannelHandlerContext ctx, HttpResponseStatus status, byte[] bytes, String type) {
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length).set(HttpHeaderNames.CONTENT_TYPE, type)
            .set(HttpHeaderNames.CONNECTION, "close");
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        channels.close().awaitUninterruptibly();
        accept.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
        io.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
        content.shutdownNow();
    }
}
