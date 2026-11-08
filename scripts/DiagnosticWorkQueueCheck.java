package net.methanium.veiled.debug.client;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Controlled gates exercise queue races without sleeps or external services. */
public final class DiagnosticWorkQueueCheck {
    private static int passed;

    public static void main(String[] arguments) throws Exception {
        run("worker identity and validation", DiagnosticWorkQueueCheck::workerIdentity);
        run("bounded submissions", DiagnosticWorkQueueCheck::boundedSubmissions);
        run("full queue control acceptance", DiagnosticWorkQueueCheck::controlReplacesPending);
        run("latest control supersedes earlier control", DiagnosticWorkQueueCheck::latestControl);
        run("discard callbacks run outside lock", DiagnosticWorkQueueCheck::callbackOutsideLock);
        run("reentrant control retains latest cleanup", DiagnosticWorkQueueCheck::reentrantControl);
        run("shutdown drains and rejects later work", DiagnosticWorkQueueCheck::shutdown);
        run("ordinary task failures", DiagnosticWorkQueueCheck::taskFailures);
        run("accounting failures cannot strand work", DiagnosticWorkQueueCheck::accountingFailures);
        run("fatal errors propagate and complete futures", DiagnosticWorkQueueCheck::fatalErrors);
        run("concurrent bounded submissions", DiagnosticWorkQueueCheck::concurrentSubmissions);
        System.out.println("DiagnosticWorkQueue checks passed: " + passed);
    }

    private static void workerIdentity() throws Exception {
        illegal(() -> new DiagnosticWorkQueue(0, () -> {}));
        illegal(() -> new DiagnosticWorkQueue(-1, () -> {}));
        var queue = new DiagnosticWorkQueue(1, () -> {});
        Thread caller = Thread.currentThread();
        try {
            equal("worker", result(queue.submit(() -> {
                require(Thread.currentThread() != caller, "work must not run on submitting thread");
                require(Thread.currentThread().isDaemon(), "worker must be a daemon");
                equal("Veiled-Client-Diagnostics", Thread.currentThread().getName(), "worker name");
                return "worker";
            })), "worker result");
        } finally { result(queue.shutdown(() -> "closed")); }
    }

    private static void boundedSubmissions() throws Exception {
        var dropped = new AtomicInteger();
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var first = queue.submit(() -> "first");
            var second = queue.submit(() -> "second");
            var rejected = queue.submit(() -> { throw new AssertionError("rejected work executed"); });
            equal(DiagnosticWorkQueue.REJECTED, result(rejected), "full queue result");
            equal(1, dropped.get(), "rejected work accounting");
            require(!active.isDone() && !first.isDone() && !second.isDone(), "running and queued work remain pending");
            release.countDown();
            equal("running", result(active), "running task unaffected");
            equal("first", result(first), "first queued result");
            equal("second", result(second), "second queued result");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void controlReplacesPending() throws Exception {
        var dropped = new AtomicInteger();
        var executed = new AtomicInteger();
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var first = queue.submit(() -> { executed.incrementAndGet(); return "removed first"; });
            var second = queue.submit(() -> { executed.incrementAndGet(); return "removed second"; });
            var control = queue.control(() -> "cleanup");
            equal(DiagnosticWorkQueue.DISCARDED, result(first), "first removed future completes");
            equal(DiagnosticWorkQueue.DISCARDED, result(second), "second removed future completes");
            equal(2, dropped.get(), "every discarded task counted");
            require(!active.isDone() && !control.isDone(), "control must wait for running operation");
            release.countDown();
            equal("running", result(active), "running work not interrupted");
            equal("cleanup", result(control), "control accepted despite previously full queue");
            equal(0, executed.get(), "discarded operations never run");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void latestControl() throws Exception {
        var queue = new DiagnosticWorkQueue(1, () -> {});
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var earlier = queue.control(() -> { throw new AssertionError("superseded control ran"); });
            var latest = queue.control(() -> "latest cleanup");
            equal(DiagnosticWorkQueue.DISCARDED, result(earlier), "superseded control future");
            release.countDown();
            result(active);
            equal("latest cleanup", result(latest), "latest cleanup retained");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void callbackOutsideLock() throws Exception {
        var queue = new DiagnosticWorkQueue(1, () -> {});
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var pending = queue.submit(() -> "discarded operation");
            var reentered = new AtomicReference<CompletableFuture<String>>();
            var callback = pending.whenComplete((value, failure) -> {
                var submitted = new CountDownLatch(1);
                Thread other = new Thread(() -> {
                    try { reentered.set(queue.submit(() -> "must not displace control")); }
                    finally { submitted.countDown(); }
                }, "diagnostic-queue-reentry-check");
                other.setDaemon(true);
                other.start();
                // If completion held submissionLock, this other thread could not
                // finish its submission until this callback returned.
                awaitUnchecked(submitted);
            });
            var control = queue.control(() -> "control remains queued");
            equal(DiagnosticWorkQueue.DISCARDED, result(callback), "callback completed without queue lock");
            equal(DiagnosticWorkQueue.REJECTED, result(reentered.get()), "control enqueued before discard callback");
            release.countDown();
            result(active);
            equal("control remains queued", result(control), "reentrant submit cannot displace cleanup");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void reentrantControl() throws Exception {
        var queue = new DiagnosticWorkQueue(1, () -> {});
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var pending = queue.submit(() -> "discarded operation");
            var latest = new AtomicReference<CompletableFuture<String>>();
            var callback = pending.whenComplete((value, failure) ->
                latest.set(queue.control(() -> "newer complete cleanup intent")));
            var earlier = queue.control(() -> { throw new AssertionError("earlier cleanup must be superseded"); });
            result(callback);
            equal(DiagnosticWorkQueue.DISCARDED, result(earlier), "callback can supersede queued control");
            release.countDown();
            result(active);
            equal("newer complete cleanup intent", result(latest.get()), "newest cleanup survives callback reentry");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void shutdown() throws Exception {
        var dropped = new AtomicInteger();
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var cleanups = new AtomicInteger();
        try {
            var active = blocked(queue, started, release);
            await(started);
            var first = queue.submit(() -> { throw new AssertionError("pending work must be discarded"); });
            var second = queue.submit(() -> { throw new AssertionError("pending work must be discarded"); });
            var fromCallback = new AtomicReference<CompletableFuture<String>>();
            var callback = first.whenComplete((value, failure) ->
                fromCallback.set(queue.control(() -> "too late")));
            var cleanup = queue.shutdown(() -> { cleanups.incrementAndGet(); return "final cleanup"; });
            equal(DiagnosticWorkQueue.DISCARDED, result(first), "first shutdown discard");
            equal(DiagnosticWorkQueue.DISCARDED, result(second), "second shutdown discard");
            result(callback);
            equal(DiagnosticWorkQueue.REJECTED, result(fromCallback.get()), "shutdown published before callbacks");
            equal(DiagnosticWorkQueue.REJECTED, result(queue.submit(() -> "late submit")), "submit rejected after shutdown");
            equal(DiagnosticWorkQueue.REJECTED, result(queue.control(() -> "late control")), "control rejected after shutdown");
            equal(DiagnosticWorkQueue.REJECTED, result(queue.shutdown(() -> "late cleanup")), "duplicate shutdown rejected");
            require(!active.isDone() && !cleanup.isDone(), "shutdown does not interrupt active operation");
            release.countDown();
            equal("running", result(active), "active operation finishes normally");
            equal("final cleanup", result(cleanup), "shutdown cleanup runs");
            equal(1, cleanups.get(), "final cleanup runs once");
            equal(6, dropped.get(), "discarded and rejected work counted");
        } finally { release.countDown(); }
    }

    private static void taskFailures() throws Exception {
        var dropped = new AtomicInteger();
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        try {
            equal(DiagnosticWorkQueue.FAILED, result(queue.submit(() -> { throw new IOException("private message"); })), "checked exception contained");
            equal(DiagnosticWorkQueue.FAILED, result(queue.submit(() -> { throw new IllegalStateException("private message"); })), "runtime exception contained");
            equal(DiagnosticWorkQueue.FAILED, result(queue.control(() -> { throw new LinkageError("private message"); })), "linkage error contained");
            equal("healthy", result(queue.submit(() -> "healthy")), "worker continues after handled failures");
            equal(3, dropped.get(), "each failed operation counted");
        } finally { result(queue.shutdown(() -> "closed")); }
    }

    private static void accountingFailures() throws Exception {
        var queue = new DiagnosticWorkQueue(1, () -> { throw new AssertionError("accounting failed"); });
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try {
            var active = blocked(queue, started, release);
            await(started);
            var discarded = queue.submit(() -> "discarded");
            equal(DiagnosticWorkQueue.REJECTED, result(queue.submit(() -> "rejected")), "counter failure must not mask rejection");
            var control = queue.control(() -> { throw new IOException("operation failed"); });
            equal(DiagnosticWorkQueue.DISCARDED, result(discarded), "counter failure must not strand discarded future");
            release.countDown();
            result(active);
            equal(DiagnosticWorkQueue.FAILED, result(control), "counter failure must not mask operation failure");
            equal("healthy", result(queue.submit(() -> "healthy")), "counter failure must not stop worker");
        } finally {
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static void fatalErrors() throws Exception {
        var dropped = new AtomicInteger();
        var uncaught = new ArrayBlockingQueue<Throwable>(2);
        var previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, failure) -> {
            if (thread.getName().equals("Veiled-Client-Diagnostics")) uncaught.offer(failure);
            else if (previousHandler != null) previousHandler.uncaughtException(thread, failure);
        });
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        try {
            var vmFailure = new SyntheticVmError();
            exceptional(queue.submit(() -> { throw vmFailure; }), vmFailure);
            require(uncaught.poll(5, TimeUnit.SECONDS) == vmFailure, "VM error must escape the worker task");
            var threadDeath = new ThreadDeath();
            exceptional(queue.submit(() -> { throw threadDeath; }), threadDeath);
            require(uncaught.poll(5, TimeUnit.SECONDS) == threadDeath, "ThreadDeath must escape the worker task");
            equal("replacement worker", result(queue.submit(() -> "replacement worker")), "executor remains usable after worker death");
            equal(2, dropped.get(), "fatal task failures counted");
        } finally {
            try { result(queue.shutdown(() -> "closed")); }
            finally { Thread.setDefaultUncaughtExceptionHandler(previousHandler); }
        }
    }

    private static void concurrentSubmissions() throws Exception {
        var dropped = new AtomicInteger();
        var executed = new AtomicInteger();
        var queue = new DiagnosticWorkQueue(2, dropped::incrementAndGet);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        var submit = new CountDownLatch(1);
        var results = new java.util.concurrent.ConcurrentLinkedQueue<CompletableFuture<String>>();
        List<Thread> submitters = new ArrayList<>();
        try {
            var active = blocked(queue, started, release);
            await(started);
            for (int i = 0; i < 8; i++) {
                Thread thread = new Thread(() -> {
                    awaitUnchecked(submit);
                    results.add(queue.submit(() -> { executed.incrementAndGet(); return "queued"; }));
                });
                thread.setDaemon(true);
                submitters.add(thread);
                thread.start();
            }
            submit.countDown();
            for (Thread thread : submitters) {
                thread.join(5000);
                require(!thread.isAlive(), "concurrent submission must not block");
            }
            equal(8, results.size(), "all concurrent callers receive futures");
            equal(2, results.stream().filter(future -> !future.isDone()).count(), "concurrent capacity bound");
            var control = queue.control(() -> "cleanup");
            for (var future : results) {
                String value = result(future);
                require(value.equals(DiagnosticWorkQueue.REJECTED) || value.equals(DiagnosticWorkQueue.DISCARDED),
                    "every pending or rejected future terminates");
            }
            equal(8, dropped.get(), "concurrent discard and rejection accounting");
            release.countDown();
            result(active);
            result(control);
            equal(0, executed.get(), "none of the discarded concurrent work runs");
        } finally {
            submit.countDown();
            release.countDown();
            result(queue.shutdown(() -> "closed"));
        }
    }

    private static CompletableFuture<String> blocked(DiagnosticWorkQueue queue, CountDownLatch started, CountDownLatch release) {
        return queue.submit(() -> {
            started.countDown();
            await(release);
            return "running";
        });
    }

    private static String result(CompletableFuture<String> future) throws Exception {
        return future.get(5, TimeUnit.SECONDS);
    }

    private static void exceptional(CompletableFuture<String> future, Throwable expected) throws Exception {
        try { result(future); }
        catch (ExecutionException failure) {
            require(failure.getCause() == expected, "future must preserve the fatal error instance");
            return;
        }
        throw new AssertionError("fatal operation future completed normally");
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        require(latch.await(5, TimeUnit.SECONDS), "controlled operation timed out");
    }

    private static void awaitUnchecked(CountDownLatch latch) {
        try { await(latch); }
        catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("unexpected interruption", failure);
        }
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }

    private static void run(String name, Check check) throws Exception {
        try { check.run(); passed++; }
        catch (Exception | AssertionError failure) { throw new AssertionError(name, failure); }
    }

    private static void equal(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void equal(String expected, String actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void illegal(Runnable operation) {
        try { operation.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid queue capacity accepted");
    }

    private static final class SyntheticVmError extends VirtualMachineError {
        private static final long serialVersionUID = 1L;
    }
}
