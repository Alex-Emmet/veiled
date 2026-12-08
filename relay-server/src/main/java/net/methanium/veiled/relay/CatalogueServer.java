package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;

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
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
    private final Channel managementListener;
    private final EventLoopGroup managementIo = new NioEventLoopGroup(1);
    private final Semaphore managementConnections = new Semaphore(16);
    private final ScheduledExecutorService reloadWorker = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().name("relay-catalogue-reload").factory());
    private final CatalogueStore store;
    private CatalogueFileLock useGate;
    private final CatalogueActiveGeneration active = new CatalogueActiveGeneration();
    private volatile boolean reloadFailed;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final CompletableFuture<Void> termination=new CompletableFuture<>();
    private final CompletableFuture<Void> localStop = new CompletableFuture<>();
    private volatile java.util.function.BooleanSupplier serviceReady=this::ready;
    private volatile java.util.function.Supplier<java.util.Map<String,Object>> serviceDetails=java.util.Map::of;
    public void serviceReady(java.util.function.BooleanSupplier ready) { serviceReady=ready; }
    public void serviceDetails(java.util.function.Supplier<java.util.Map<String,Object>> details) { serviceDetails=details; }

    public CatalogueServer(RelayConfiguration config) throws Exception { this(config, CatalogueObservations.NONE); }

    CatalogueServer(RelayConfiguration config, CatalogueObservations observations) throws Exception {
        this(config, observations, config.port(), config.managementPort(), null);
    }

    CatalogueServer(RelayConfiguration config, CatalogueObservations observations, int port, int managementPort,
            Consumer<Runnable> reloadScheduler) throws Exception {
        this.observations = observations;
        content = new ThreadPoolExecutor(config.contentWorkers(), config.contentWorkers(), 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(config.contentQueue()), Thread.ofPlatform().name("relay-content-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
        connections = new Semaphore(config.contentWorkers() + config.contentQueue());
        store = new CatalogueStore(config.catalogueRoot());
        try {
            useGate = store.useGate();
            reload();
            if (config.managementAddress() != null) {
                managementListener = new ServerBootstrap().group(managementIo).channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override protected void initChannel(SocketChannel channel) {
                            if (!managementConnections.tryAcquire()) { channel.close(); return; }
                            channels.add(channel);
                            channel.closeFuture().addListener(ignored -> managementConnections.release());
                            channel.pipeline().addLast(new ReadTimeoutHandler(5), new WriteTimeoutHandler(5),
                                new HttpServerCodec(1024, 4096, 1024), new HttpObjectAggregator(0), new Handler(true));
                        }
                    }).bind(config.managementAddress(), managementPort).sync().channel();
                channels.add(managementListener);
                managementListener.closeFuture().addListener(ignored -> {
                    if (!closed.get()) termination.completeExceptionally(new IllegalStateException("Catalogue management listener stopped"));
                });
            } else {
                managementListener = null;
            }
            listener = new ServerBootstrap().group(accept, io).channel(NioServerSocketChannel.class)
                .childOption(ChannelOption.WRITE_BUFFER_WATER_MARK, new WriteBufferWaterMark(32 * 1024, 128 * 1024))
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) {
                        if (!connections.tryAcquire()) { channel.close(); return; }
                        channels.add(channel);
                        channel.closeFuture().addListener(ignored -> connections.release());
                        channel.pipeline().addLast(new ReadTimeoutHandler(30), new WriteTimeoutHandler(30),
                            new HttpServerCodec(4096, 8192, 8192), new HttpObjectAggregator(1024), new Handler(false));
                    }
                }).bind(config.bindAddress(), port).sync().channel();
            channels.add(listener);
            listener.closeFuture().addListener(ignored -> { if (!closed.get()) termination.completeExceptionally(new IllegalStateException("Catalogue listener stopped")); });
            if (reloadScheduler == null) reloadWorker.scheduleWithFixedDelay(this::reload, 1, 1, TimeUnit.SECONDS);
            else reloadScheduler.accept(this::reloadSynchronously);
        } catch (Exception | Error failure) {
            try { close(); }
            catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public void await() throws InterruptedException { listener.closeFuture().sync(); }

    InetSocketAddress localAddress() { return (InetSocketAddress) listener.localAddress(); }
    InetSocketAddress managementLocalAddress() { return (InetSocketAddress) managementListener.localAddress(); }

    private final class Handler extends SimpleChannelInboundHandler<FullHttpRequest> {
        private final boolean managementOnly;
        private boolean requested;
        Handler(boolean managementOnly) { this.managementOnly = managementOnly; }

        @Override protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            var route = CatalogueObservations.classify(request.uri());
            if (requested || !request.decoderResult().isSuccess() || request.method() != HttpMethod.GET || request.content().isReadable()) {
                observations.completed(route, 400, 0, 0, false);
                ctx.close();
                return;
            }
            requested = true;
            ctx.channel().attr(TIMING).set(new Timing(observations, route, System.nanoTime()));
            if (request.uri().equals("/ready") || managementOnly) {
                if (request.uri().equals("/ready") && ctx.channel().remoteAddress() instanceof java.net.InetSocketAddress address
                        && address.getAddress().isLoopbackAddress()) {
                    serveReadiness(ctx);
                } else {
                    reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
                }
                return;
            }
            ctx.pipeline().remove(ReadTimeoutHandler.class);
            String uri = request.uri();
            String etag = request.headers().get(HttpHeaderNames.IF_NONE_MATCH);
            ctx.channel().config().setAutoRead(false);
            var task = new ContentTask(ctx, route, uri, etag, active.retain());
            try {
                content.execute(task);
            } catch (RejectedExecutionException overloaded) {
                task.retire();
                observations.rejected(route);
                reply(ctx, HttpResponseStatus.SERVICE_UNAVAILABLE, new byte[0], "text/plain");
            } catch (RuntimeException | Error failure) {
                task.retire();
                throw failure;
            }
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable failure) {
            record(ctx, 0, 0, false);
            ctx.close();
        }
    }

    private final class ContentTask implements Runnable {
        private final ChannelHandlerContext ctx;
        private final CatalogueObservations.Route route;
        private final String uri;
        private final String etag;
        private final CatalogueActiveGeneration.Reader reader;

        ContentTask(ChannelHandlerContext ctx, CatalogueObservations.Route route, String uri, String etag,
                CatalogueActiveGeneration.Reader reader) {
            this.ctx = ctx;
            this.route = route;
            this.uri = uri;
            this.etag = etag;
            this.reader = reader;
        }

        @Override public void run() {
            try {
                serve(ctx, uri, etag, reader.snapshot());
            } catch (CatalogueIndexEncoding.Limit limit) {
                reply(ctx, HttpResponseStatus.NOT_ACCEPTABLE, "catalogue_response_limit".getBytes(StandardCharsets.UTF_8), "text/plain");
            } catch (IllegalArgumentException failure) {
                if (!Boolean.TRUE.equals(ctx.channel().attr(RESPONSE_STARTED).get()))
                    reply(ctx, HttpResponseStatus.BAD_REQUEST, "invalid_request".getBytes(StandardCharsets.UTF_8), "text/plain");
                else ctx.close();
            } catch (Exception failure) {
                if (!(failure instanceof java.nio.channels.ClosedChannelException || failure instanceof java.net.SocketException
                        || failure instanceof io.netty.handler.timeout.TimeoutException || failure instanceof InterruptedException))
                    observations.failed(route, failure);
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                System.err.println("Catalogue request failed: " + failure.getClass().getSimpleName());
                if (!Boolean.TRUE.equals(ctx.channel().attr(RESPONSE_STARTED).get()))
                    reply(ctx, HttpResponseStatus.INTERNAL_SERVER_ERROR, "catalogue_unavailable".getBytes(StandardCharsets.UTF_8), "text/plain");
                else {
                    record(ctx, 200, 0, false);
                    ctx.close();
                }
            } finally {
                retire();
            }
        }

        void retire() {
            try { reader.close(); }
            catch (java.io.IOException failure) { observations.failed(route, failure); }
        }
    }

    private void reloadSynchronously() {
        try {
            reloadWorker.submit(this::reload).get();
        } catch (RejectedExecutionException | CancellationException stopped) {
            if (!closed.get()) throw stopped;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failed) {
            throw new CompletionException(failed.getCause());
        }
    }

    private void reload() {
        if (closed.get()) return;
        try {
            if (active.reload(store, store::snapshot)) reloadFailed = false;
        } catch (Exception failure) {
            if (!reloadFailed) observations.failed(CatalogueObservations.Route.READINESS, failure);
            reloadFailed = true;
        }
    }

    private void serveReadiness(ChannelHandlerContext ctx) {
        boolean ready=serviceReady.getAsBoolean();
        var details=new java.util.LinkedHashMap<String,Object>(serviceDetails.get()); details.put("ready",ready);
        details.put("catalogueReloadFailed", reloadFailed);
        String identity = active.identity();
        if (identity != null) details.put("catalogueGeneration", identity);
        byte[] body=StrictJson.GSON.toJson(details).getBytes(StandardCharsets.UTF_8);
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        var response=new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,ready?HttpResponseStatus.OK:HttpResponseStatus.SERVICE_UNAVAILABLE,Unpooled.wrappedBuffer(body));
        response.headers().set(HttpHeaderNames.CACHE_CONTROL,"no-store").set(HttpHeaderNames.CONTENT_TYPE,"application/json").set(HttpHeaderNames.CONTENT_LENGTH,body.length).set(HttpHeaderNames.CONNECTION,"close");
        sendFinal(ctx, response, ready ? 200 : 503, body.length);
    }

    private void serve(ChannelHandlerContext ctx, String uri, String suppliedEtag, CatalogueSnapshot latest) throws Exception {
        if (!ctx.channel().isActive()) return;
        var query = new QueryStringDecoder(uri);
        String path = query.path();
        if (path.equals("/v6/map-versions") || path.startsWith("/v6/map-versions/") || path.startsWith("/v6/map-releases/")
                || path.equals("/v6/map-families") || path.equals("/v6/map-family-versions")) {
            serveVersionIndex(ctx, query, suppliedEtag, latest);
            return;
        }
        boolean aware = path.equals("/v5/map-families") || path.startsWith("/v5/map-release-family/") || path.equals("/v3/maps");
        boolean paged = path.equals("/v4/map-families") || path.startsWith("/v4/map-release-family/")
            || path.equals("/v5/map-families") || path.startsWith("/v5/map-release-family/");
        if (paged || aware || path.equals("/v3/map-families") || path.equals("/v1/maps") || path.equals("/v2/maps")) {
            if (replyIfIndexUnavailable(ctx, latest)) return;
            boolean selectedRelease = path.startsWith("/v4/map-release-family/");
            boolean filtered = query.parameters().containsKey("compatibility");
            if (!aware && latest.hasModern() && !selectedRelease && !filtered) {
                reply(ctx, HttpResponseStatus.NOT_ACCEPTABLE,
                    "Catalogue contains releases that require package format v3".getBytes(StandardCharsets.UTF_8), "text/plain");
                return;
            }
            var snapshot = aware ? latest : latest.historical();
            if (paged) {
                serveFamilyPage(ctx, snapshot, query, suppliedEtag);
                return;
            }
            boolean families = path.equals("/v3/map-families");
            MapCompatibility compatibility = null;
            if (uri.indexOf('?') >= 0) {
                if (families || !query.parameters().keySet().equals(java.util.Set.of("compatibility"))
                        || query.parameters().get("compatibility").size() != 1) {
                    throw new IllegalArgumentException("Invalid catalogue query");
                }
                compatibility = queryObject(query, "compatibility", MapCompatibility.class);
            }

            var index = families ? snapshot.families() : snapshot.releases(path.equals("/v1/maps"), compatibility);
            replyIndex(ctx, index, suppliedEtag);
            return;
        }
        String[] parts = query.path().split("/", -1);
        if (parts.length == 4 && parts[1].equals("v1") && parts[2].equals("map-preview-pages")) {
            var page = query.parameters().get("page");
            if (query.parameters().size() != 1 || page == null || page.size() != 1 || !page.getFirst().matches("0|[1-9][0-9]{0,7}")) {
                reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
                return;
            }
            String identity = routeKey(ctx, parts[3], PackagePaths::requireHash);
            if (identity == null) return;
            byte[] bytes = store.previewPage(identity, Integer.parseInt(page.getFirst()));
            if (bytes == null) reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            else reply(ctx, HttpResponseStatus.OK, bytes, "application/octet-stream");
            return;
        }
        if (parts.length != 4 || !java.util.Set.of("v1", "v2", "v3").contains(parts[1]) || !query.parameters().isEmpty()
                || parts[1].equals("v3") && !parts[2].equals("map-releases")
                || parts[1].equals("v1") && parts[2].equals("map-media")) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            return;
        }
        if (parts[2].equals("map-releases")) {
            if (replyIfIndexUnavailable(ctx, latest)) return;
            String releaseId = routeKey(ctx, parts[3], PackagePaths::requireId);
            if (releaseId == null) return;
            var descriptor = latest.release(releaseId, parts[1].charAt(1) - '0');
            if (descriptor == null) reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            else replyIndex(ctx, descriptor, suppliedEtag, null, null, true);
            return;
        }
        Path file;
        try { file = store.object(parts[2], parts[3]); }
        catch (IllegalArgumentException invalid) { reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain"); return; }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            return;
        }
        String etag = "\"" + parts[3] + "\"";
        if (etag.equals(suppliedEtag)) {
            reply(ctx, HttpResponseStatus.NOT_MODIFIED, new byte[0], "application/octet-stream");
            return;
        }
        var headers = new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK);
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        headers.headers().set(HttpHeaderNames.CONTENT_LENGTH, Files.size(file));
        headers.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/octet-stream");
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

    private void serveVersionIndex(ChannelHandlerContext ctx, QueryStringDecoder query, String suppliedEtag,
            CatalogueSnapshot snapshot) throws java.io.IOException {
        if (replyIfIndexUnavailable(ctx, snapshot)) return;

        String path = query.path();
        var parameters = query.parameters();
        if (path.equals("/v6/map-families") || path.equals("/v6/map-family-versions")) {
            boolean families = path.equals("/v6/map-families");
            String filter = families ? "compatibility" : "family";
            if (!parameters.containsKey(filter) || !java.util.Set.of(filter, "cursor").containsAll(parameters.keySet())
                    || parameters.values().stream().anyMatch(values -> values.size() != 1)) {
                throw new IllegalArgumentException("Invalid catalogue query");
            }
            String cursor = parameters.containsKey("cursor") ? parameters.get("cursor").getFirst() : null;
            var page = families ? snapshot.familyPage(cursor, queryObject(query, filter, MapCompatibility.class))
                : snapshot.familyVersions(queryObject(query, filter, MapFamilyKey.class), cursor);
            replyPage(ctx, snapshot, page, suppliedEtag);
            return;
        }
        if (path.equals("/v6/map-versions")) {
            if (!java.util.Set.of("cursor", "family", "compatibility", "search").containsAll(parameters.keySet())
                    || parameters.values().stream().anyMatch(values -> values.size() != 1)) {
                throw new IllegalArgumentException("Invalid catalogue version query");
            }
            String cursor = parameters.containsKey("cursor") ? parameters.get("cursor").getFirst() : null;
            var filter = new CatalogueSnapshot.VersionQuery(queryObject(query, "family", MapFamilyKey.class),
                queryObject(query, "compatibility", MapCompatibility.class));
            String search = parameters.getOrDefault("search", java.util.List.of("")).getFirst();
            if (search.length() > 128 || search.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Invalid catalogue search");
            }
            var page = snapshot.versionPage(filter, search.toLowerCase(java.util.Locale.ROOT), cursor);
            replyPage(ctx, snapshot, page, suppliedEtag);
            return;
        }

        if (!parameters.isEmpty()) throw new IllegalArgumentException("Unexpected direct catalogue lookup query");
        boolean release = path.startsWith("/v6/map-releases/");
        String id = PackagePaths.requireId(path.substring(path.lastIndexOf('/') + 1));
        if (!path.equals((release ? "/v6/map-releases/" : "/v6/map-versions/") + id)) {
            throw new IllegalArgumentException("Invalid catalogue lookup path");
        }
        var index = release ? snapshot.release(id, 3) : snapshot.version(id);
        if (index == null) reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
        else replyIndex(ctx, index, suppliedEtag);
    }

    private static String routeKey(ChannelHandlerContext ctx, String value, java.util.function.UnaryOperator<String> validate) {
        try {
            return validate.apply(value);
        } catch (IllegalArgumentException invalid) {
            reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
            return null;
        }
    }

    private static boolean replyIfIndexUnavailable(ChannelHandlerContext ctx, CatalogueSnapshot current) {
        if (current != null) return false;
        reply(ctx, HttpResponseStatus.SERVICE_UNAVAILABLE, new byte[0], "text/plain");
        return true;
    }

    private void replyPage(ChannelHandlerContext ctx, CatalogueSnapshot current, CatalogueSnapshot.Page page, String etag) throws java.io.IOException {
        if (page == null || !active.current(current)) reply(ctx, HttpResponseStatus.CONFLICT, new byte[0], "text/plain");
        else replyIndex(ctx, page.index(), etag, page.nextCursor(), page.previousCursor(), false);
    }

    private static <T> T queryObject(QueryStringDecoder query, String name, Class<T> type) {
        var values = query.parameters().get(name);
        if (values == null) return null;
        try {
            return StrictJson.decode(StrictJson.parse(values.getFirst().getBytes(StandardCharsets.UTF_8)), type);
        } catch (java.io.IOException invalid) {
            throw new IllegalArgumentException("Invalid catalogue " + name + " query", invalid);
        }
    }

    private void serveFamilyPage(ChannelHandlerContext ctx, CatalogueSnapshot snapshot, QueryStringDecoder query,
            String suppliedEtag) throws java.io.IOException {
        var parameters = query.parameters();
        if (query.path().endsWith("/map-families")) {
            var cursors = parameters.get("cursor");
            if (!parameters.isEmpty() && (parameters.size() != 1 || cursors == null || cursors.size() != 1))
                throw new IllegalArgumentException("Invalid catalogue page query");
            var page = snapshot.familyPage(cursors == null ? null : cursors.getFirst());
            if (page == null) {
                reply(ctx, HttpResponseStatus.CONFLICT, new byte[0], "text/plain");
                return;
            }
            replyIndex(ctx, page.index(), suppliedEtag, page.nextCursor(), null, false);
            return;
        }
        if (!parameters.isEmpty()) throw new IllegalArgumentException("Unexpected release family query");
        String releaseId = PackagePaths.requireId(query.path().substring("/v4/map-release-family/".length()));
        var family = snapshot.familyForRelease(releaseId);
        if (family == null) reply(ctx, HttpResponseStatus.NOT_FOUND, new byte[0], "text/plain");
        else replyIndex(ctx, family, suppliedEtag);
    }

    private static void replyIndex(ChannelHandlerContext ctx, CatalogueSnapshot.Index index, String suppliedEtag) throws java.io.IOException {
        replyIndex(ctx, index, suppliedEtag, null, null, false);
    }

    private static void replyIndex(ChannelHandlerContext ctx, CatalogueSnapshot.Index index, String suppliedEtag,
            String nextCursor, String previousCursor, boolean immutable) throws java.io.IOException {
        if (!ctx.channel().isActive()) return;
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        boolean unchanged = index.etag().equals(suppliedEtag);
        var status = unchanged ? HttpResponseStatus.NOT_MODIFIED : HttpResponseStatus.OK;
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status,
            unchanged ? Unpooled.EMPTY_BUFFER : index.body());
        int length = response.content().readableBytes();
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, length).set(HttpHeaderNames.CONTENT_TYPE, "application/json")
            .set(HttpHeaderNames.ETAG, index.etag()).set(HttpHeaderNames.CONNECTION, "close");
        if (immutable) response.headers().set(HttpHeaderNames.CACHE_CONTROL, "public, max-age=31536000, immutable");
        if (previousCursor != null) response.headers().set("Veiled-Previous-Cursor", previousCursor);
        if (nextCursor != null) response.headers().set("Veiled-Next-Cursor", nextCursor);
        try {
            sendFinal(ctx, response, status.code(), length).await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException("Catalogue response interrupted");
        }
    }

    private static void reply(ChannelHandlerContext ctx, HttpResponseStatus status, byte[] bytes, String type) {
        ctx.channel().attr(RESPONSE_STARTED).set(true);
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length).set(HttpHeaderNames.CONTENT_TYPE, type)
            .set(HttpHeaderNames.CONNECTION, "close");
        sendFinal(ctx, response, status.code(), bytes.length);
    }

    private static ChannelFuture sendFinal(ChannelHandlerContext ctx, Object payload, int status, long bytes) {
        return ctx.writeAndFlush(payload).addListener(completed -> record(ctx, status,
            completed.isSuccess() || payload == LastHttpContent.EMPTY_LAST_CONTENT ? bytes : 0, completed.isSuccess()))
            .addListener(ChannelFutureListener.CLOSE);
    }

    private static void record(ChannelHandlerContext ctx, int status, long bytes, boolean written) {
        var timing = ctx.channel().attr(TIMING).getAndSet(null);
        if (timing != null) timing.observations().completed(timing.route(), status, System.nanoTime() - timing.started(), bytes, written);
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            for (var pending : reloadWorker.shutdownNow()) {
                if (pending instanceof Future<?> future) future.cancel(false);
            }
            channels.close().awaitUninterruptibly();
            accept.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
            io.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
            managementIo.shutdownGracefully(0, 5, TimeUnit.SECONDS).awaitUninterruptibly();
        } finally {
            for (var pending : content.shutdownNow()) {
                if (pending instanceof ContentTask task) task.retire();
            }
            if (content.isTerminated() && reloadWorker.isTerminated()) finishLocalStop();
            else Thread.ofPlatform().daemon().name("relay-catalogue-readers-stop").start(this::drainReaders);
            termination.complete(null);
        }
    }

    private void drainReaders() {
        boolean interrupted = false;
        while (true) {
            try {
                ManagedService.awaitTermination(content);
                ManagedService.awaitTermination(reloadWorker);
                break;
            } catch (InterruptedException stop) {
                interrupted = true;
            }
        }
        try { finishLocalStop(); }
        finally { if (interrupted) Thread.currentThread().interrupt(); }
    }

    private void finishLocalStop() {
        try (var use = useGate; active) {
        } catch (java.io.IOException failure) {
            localStop.completeExceptionally(failure);
            return;
        }
        localStop.complete(null);
    }

    @Override public void awaitLocalStop() throws InterruptedException {
        try { localStop.get(); }
        catch (ExecutionException failure) { throw new CompletionException(failure.getCause()); }
    }

    @Override public CompletionStage<Void> termination() { return termination; }
    @Override public boolean ready() { return !closed.get() && !termination.isDone() && listener!=null && listener.isActive() && active.ready(); }
}
