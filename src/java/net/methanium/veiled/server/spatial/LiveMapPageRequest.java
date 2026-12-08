package net.methanium.veiled.server.spatial;

import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Cancel;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Reply;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Request;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LiveMapPageRequest {
    private static final byte[] FAILED = new byte[0];

    private Request request;
    private WorldIoExecutor.CancellableSubmission<byte[]> work;
    private CompletableFuture<byte[]> reply;
    private int admittedAt = -1;

    public boolean canAdmit(int tick) {
        return request == null && admittedAt != tick;
    }

    public CompletableFuture<Void> submit(MinecraftServer server, Request incoming, Callable<byte[]> read,
            Consumer<Throwable> failed) {
        return submit(server, incoming, read, failed, new IoCancellation());
    }

    public CompletableFuture<Void> submit(MinecraftServer server, Request incoming, Callable<byte[]> read,
            Consumer<Throwable> failed, IoCancellation cancellation) {
        int tick = server.getTickCount();
        if (!canAdmit(tick)) return CompletableFuture.completedFuture(null);

        var submission = CartographyEncoding.viewport(server).submitCancellable(read, cancellation::request);
        if (!submission.admitted()) return submission.workerFinished();
        admittedAt = tick;
        request = incoming;
        work = submission;
        reply = submission.completion().exceptionally(failure -> {
            if (!(failure instanceof CancellationException)) failed.accept(failure);
            return FAILED;
        });
        return submission.workerFinished();
    }

    public void offer(AssetSendScheduler scheduler, Object key, ServerPlayer player, BooleanSupplier current) {
        if (work == null || !work.workerFinished().isDone()) return;

        var expected = request;
        byte[] bytes = reply.join();
        scheduler.offer(key, player, () -> bytes.length + 512, sender -> {
            if (request != expected || !current.getAsBoolean()) return false;
            cancel();
            sender.send(new Reply(expected.scope(), expected.view(), expected.generation(), expected.serial(), bytes));
            return false;
        });
    }

    public boolean cancel(Cancel cancel) {
        if (request == null || !request.scope().equals(cancel.scope()) || !request.view().equals(cancel.view())
                || request.generation() != cancel.generation() || request.serial() != cancel.serial()) return false;
        cancel();
        return true;
    }

    public void cancel() {
        if (work != null) work.cancel();
        work = null;
        request = null;
        reply = null;
    }
}
