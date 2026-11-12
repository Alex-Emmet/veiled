package net.methanium.veiled.debug.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import net.methanium.veiled.client.diagnostics.ClientDiagnosticsSettings;

/** Boundary checks run without Minecraft, Fabric, a Sentry SDK, or network access. */
public final class DiagnosticBoundaryCheck {
    private static final String MESSAGE_SECRET = "PRIVATE_MESSAGE_TOKEN_93f17";
    private static final String PATH_SECRET = "PRIVATE_HOME_TOKEN_54c82";
    private static final UUID SESSION = new UUID(0, 100);
    private static final ClientFlightRecorder.Snapshot EMPTY_TIMELINE =
        new ClientFlightRecorder.Snapshot(List.of(), List.of());
    private static int passed;
    private static long nextId;
    private static Path work;

    public static void main(String[] arguments) throws Exception {
        work = Path.of(arguments[0]);
        Files.createDirectories(work);
        run("nested messages and source paths", DiagnosticBoundaryCheck::messagePrivacy);
        run("bounded causes, cycles, and stacks", DiagnosticBoundaryCheck::failureBounds);
        run("message independent grouping", DiagnosticBoundaryCheck::fingerprints);
        run("expected cancellation classification", DiagnosticBoundaryCheck::expectedFailures);
        run("context allowlist and report validation", DiagnosticBoundaryCheck::contextBoundary);
        run("JSON fixture serialization", DiagnosticBoundaryCheck::jsonFixtures);
        run("store retention protects new report", DiagnosticBoundaryCheck::storeRetention);
        run("store byte cap and exact publication", DiagnosticBoundaryCheck::storeBytes);
        run("store failed publication and cleanup", DiagnosticBoundaryCheck::storeFailureCleanup);
        run("store clear respects unrelated files", DiagnosticBoundaryCheck::storeClear);
        run("settings defaults and persisted consent", DiagnosticBoundaryCheck::settingsDefaults);
        run("DSN validation", DiagnosticBoundaryCheck::dsnValidation);
        run("typed UI history and maximum report size",DiagnosticBoundaryCheck::uiHistory);
        run("presentation context rejects untyped values",DiagnosticBoundaryCheck::presentationContext);
        run("operation correlation validates exact identifiers", DiagnosticBoundaryCheck::operationContext);
        System.out.println("Diagnostic boundary checks passed: " + passed);
    }

    private static void operationContext() throws IOException {
        var values = Map.of("operation_id", SESSION.toString(), "parent_operation_id", new UUID(0, 200).toString(),
            "connection_generation", "42", "configuration_revision", "7");
        var report = new DiagnosticReport(UUID.randomUUID(), SESSION, 0, 0, DiagnosticReport.Kind.MANUAL,
            null, null, 0, 0, values, EMPTY_TIMELINE);
        equal(values, report.context(), "correlation survives projection");
        Files.writeString(work.resolve("correlation.json"), DiagnosticJson.encode(report));
        var invalid = new DiagnosticReport(UUID.randomUUID(), SESSION, 0, 0, DiagnosticReport.Kind.MANUAL,
            null, null, 0, 0, Map.of("operation_id", MESSAGE_SECRET, "parent_operation_id", "not-a-uuid",
                "connection_generation", "9223372036854775808", "configuration_revision", "-1"), EMPTY_TIMELINE);
        require(invalid.context().isEmpty(), "invalid correlation is not exported");
    }

    private static void presentationContext() {
        var valid=Map.of("room_surface","PRIVATE_ROOM","startup_stage","WAITING","panorama_state","READY",
            "map_operation_stage","DOWNLOADING","voice_state","DISABLED","launch_mode","HOST_SELECTED",
            "selection_matches","true","voice_activation_mode","PUSH_TO_TALK");
        var recorder=new ClientFlightRecorder(16,16,50_000_000,3);
        var report=new DiagnosticReport(UUID.randomUUID(),SESSION,0,0,DiagnosticReport.Kind.MANUAL,null,null,0,0,valid,recorder.snapshot());
        equal(valid,report.context(),"approved presentation context survives");
        var invalid=new java.util.HashMap<String,String>();valid.keySet().forEach(key -> invalid.put(key,MESSAGE_SECRET));
        var rejected=new DiagnosticReport(UUID.randomUUID(),SESSION,0,0,DiagnosticReport.Kind.MANUAL,null,null,0,0,invalid,recorder.snapshot());
        require(rejected.context().isEmpty(),"presentation values must be finite enums or booleans");
        require(!DiagnosticJson.encode(rejected).contains(MESSAGE_SECRET),"presentation context must not leak content");
    }

    private static void uiHistory() {
        var history=new UiHistory();
        for(int i=0;i<UiHistory.CAPACITY*2;i++)history.add(new UiMark(i,NavigationReason.RECONCILE,
            DiagnosticWorkload.WORLD,DiagnosticWorkload.LETTERS,true,false,true));
        equal(UiHistory.CAPACITY,history.snapshot().size(),"bounded UI history");
        var recorder=new ClientFlightRecorder(2048,2048,50_000_000,3);
        for(int i=0;i<2050;i++){
            recorder.frame(i*10_000_000L,true,DiagnosticWorkload.LETTERS);
            recorder.span(DiagnosticStage.LETTERS_EXTRACT,i*10_000_000L,1_000_000,1000);
        }
        var report=new DiagnosticReport(UUID.randomUUID(),SESSION,0,0,DiagnosticReport.Kind.ANOMALY,null,null,0,0,
            Map.of("workload",MESSAGE_SECRET,"navigation_reason",MESSAGE_SECRET),recorder.snapshot(),
            DiagnosticSignal.UNEXPECTED_SCREEN_REPAIR,history.snapshot());
        String json=DiagnosticJson.encode(report);
        require(!json.contains(MESSAGE_SECRET),"arbitrary enum values must not enter JSON");
        require(json.getBytes(StandardCharsets.UTF_8).length<=DiagnosticJson.MAX_BYTES,"maximum admitted history must fit the attachment");
        require(report.fingerprint().equals("veiled.client.anomaly.unexpected_screen_repair"),"stable anomaly grouping");
    }

    private static void messagePrivacy() {
        Throwable leaf = new MessageTrapException();
        leaf.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("net.methanium.veiled.Safe", "perform",
                "/home/" + PATH_SECRET + "/Safe.java", 17)
        });
        Throwable nested = new IllegalStateException(MESSAGE_SECRET, leaf);
        Throwable wrapped = new CompletionException(MESSAGE_SECRET, new ExecutionException(MESSAGE_SECRET, nested));
        wrapped.addSuppressed(new IllegalArgumentException(MESSAGE_SECRET + "_SUPPRESSED"));
        var sanitized = SanitizedFailure.capture(wrapped);
        String json = DiagnosticJson.encode(error(sanitized, Map.of()));
        require(!json.contains(MESSAGE_SECRET), "exception messages must not enter JSON");
        require(!json.contains(PATH_SECRET), "source directories must not enter JSON");
        require(!json.contains("java.lang.IllegalArgumentException"), "suppressed exception must be excluded");
        equal(4, sanitized.causes().size(), "owned nested causes");
        var source = sanitized.causes().get(3).frames().get(0);
        equal("Safe.java", source.sourceFile(), "source basename only");
        equal(17, source.line(), "source line retained");
        leaf.setStackTrace(new StackTraceElement[0]);
        equal(1, sanitized.causes().get(3).frames().size(), "capture must not retain mutable Throwable state");
        unsupported(() -> sanitized.causes().clear());
        unsupported(() -> sanitized.causes().get(3).frames().clear());
    }

    private static void failureBounds() {
        Throwable chain = new IllegalArgumentException(MESSAGE_SECRET);
        for (int i = 0; i < SanitizedFailure.MAX_CAUSES + 3; i++)
            chain = new IllegalStateException(MESSAGE_SECRET, chain);
        var bounded = SanitizedFailure.capture(chain);
        equal(SanitizedFailure.MAX_CAUSES, bounded.causes().size(), "cause cap");
        require(bounded.truncated(), "cause truncation flag");

        Throwable first = new IllegalStateException(MESSAGE_SECRET);
        Throwable second = new IllegalArgumentException(MESSAGE_SECRET);
        first.initCause(second);
        second.initCause(first);
        var cycle = SanitizedFailure.capture(first);
        equal(2, cycle.causes().size(), "identity cycle detection");
        require(cycle.truncated(), "cycle truncation flag");

        var longStack = new StackTraceElement[SanitizedFailure.MAX_FRAMES_PER_CAUSE + 17];
        Arrays.fill(longStack, new StackTraceElement("Class".repeat(100), "method\n\"\\",
            "C:\\private\\" + PATH_SECRET + "\\Windows.java", 9));
        first = new IllegalStateException(MESSAGE_SECRET);
        first.setStackTrace(longStack);
        var stack = SanitizedFailure.capture(first);
        equal(SanitizedFailure.MAX_FRAMES_PER_CAUSE, stack.causes().get(0).frames().size(), "stack cap");
        require(stack.truncated(), "stack truncation flag");
        for (var frame : stack.causes().get(0).frames()) {
            require(frame.declaringClass().length() <= 240, "identifier length bound");
            require(frame.method().matches("[A-Za-z0-9_.$<>/]+"), "identifier character allowlist");
            equal("Windows.java", frame.sourceFile(), "Windows source basename");
        }
        Throwable invalidSource = new IllegalStateException();
        invalidSource.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("Safe", "method", "photo-private.png", 1),
            new StackTraceElement("Safe", "method", "x".repeat(121) + ".java", 1),
            new StackTraceElement("Safe", "method", null, -1)
        });
        for (var frame : SanitizedFailure.capture(invalidSource).causes().get(0).frames())
            equal("", frame.sourceFile(), "non-source or unbounded filename omitted");
    }

    private static void fingerprints() {
        Throwable a = withFrame(new IllegalStateException("private one"), "perform", "First.java", 1);
        Throwable b = withFrame(new IllegalStateException("private two"), "perform", "Second.java", 999);
        var first = SanitizedFailure.capture(a);
        var second = SanitizedFailure.capture(b);
        String fingerprint = first.fingerprint(DiagnosticFailurePoint.VOICE_SOLVER);
        equal(fingerprint, second.fingerprint(DiagnosticFailurePoint.VOICE_SOLVER), "messages and line offsets excluded");
        require(fingerprint.matches("[a-f0-9]{64}"), "SHA-256 fingerprint format");
        require(!fingerprint.equals(first.fingerprint(DiagnosticFailurePoint.PHOTO_ENCODE)), "failure point affects group");
        Throwable c = withFrame(new IllegalStateException("private one"), "other", "First.java", 1);
        require(!fingerprint.equals(SanitizedFailure.capture(c).fingerprint(DiagnosticFailurePoint.VOICE_SOLVER)),
            "method affects group");
    }

    private static void expectedFailures() {
        require(SanitizedFailure.expected(new InterruptedException(MESSAGE_SECRET)), "interrupt expected");
        require(SanitizedFailure.expected(new CancellationException(MESSAGE_SECRET)), "cancellation expected");
        require(SanitizedFailure.expected(new CompletionException(MESSAGE_SECRET,
            new ExecutionException(MESSAGE_SECRET, new CancellationException(MESSAGE_SECRET)))), "wrapped cancellation expected");
        require(!SanitizedFailure.expected(new IOException(MESSAGE_SECRET)), "unexpected I/O error retained");
        require(!SanitizedFailure.expected(new IllegalStateException(MESSAGE_SECRET)), "unexpected state error retained");
        require(!SanitizedFailure.expected(null), "null is not an expected failure");
    }

    private static void contextBoundary() {
        var context = new HashMap<String, String>();
        context.put("release", "test\nrelease\twith\u0001controls");
        context.put("gpu_name", "g".repeat(250));
        context.put("player_name", MESSAGE_SECRET);
        context.put("server_address", MESSAGE_SECRET);
        context.put("role", MESSAGE_SECRET);
        context.put("raw_log", MESSAGE_SECRET);
        context.put("os", null);
        var report = manual(context, EMPTY_TIMELINE);
        equal(2, report.context().size(), "only known nonnull keys retained");
        equal("test release with controls", report.context().get("release"), "control characters removed");
        equal(180, report.context().get("gpu_name").length(), "context value bound");
        context.put("release", MESSAGE_SECRET);
        require(!DiagnosticJson.encode(report).contains(MESSAGE_SECRET), "context is a detached allowlisted copy");
        unsupported(() -> report.context().clear());
        illegal(() -> new DiagnosticReport(id(), SESSION, 0, 0, DiagnosticReport.Kind.ERROR,
            null, null, 0, 0, Map.of(), EMPTY_TIMELINE));
    }

    private static void jsonFixtures() throws IOException {
        long trigger = Long.MIN_VALUE + 10;
        var timeline = new ClientFlightRecorder.Snapshot(
            List.of(new ClientFlightRecorder.Frame(trigger - 25, 25)),
            List.of(new ClientFlightRecorder.Span(DiagnosticStage.VOICE_CAPTURE, trigger - 15, 7, 4)));
        var context = Map.of(
            "release", "quote:\" backslash:\\ newline:\n tab:\t control:\u0001",
            "gpu_name", "Unicode Ω 中 🧪 lone:\ud800",
            "build", "\u2028\u2029");
        var report = new DiagnosticReport(id(), SESSION, 1234, trigger, DiagnosticReport.Kind.MANUAL,
            null, null, 0, 0, context, timeline);
        String json = DiagnosticJson.encode(report);
        Files.writeString(work.resolve("escaped.json"), json, StandardCharsets.UTF_8);
        Files.writeString(work.resolve("private.json"), DiagnosticJson.encode(error(
            SanitizedFailure.capture(withFrame(new IllegalStateException(MESSAGE_SECRET), "perform", "/" + PATH_SECRET + "/Safe.java", 17)),
            Map.of("unknown", MESSAGE_SECRET))), StandardCharsets.UTF_8);
        var huge = new StackTraceElement[SanitizedFailure.MAX_FRAMES_PER_CAUSE + 1];
        Arrays.fill(huge, new StackTraceElement("Safe", "method", "Safe.java", 1));
        Throwable failure = new IllegalStateException(MESSAGE_SECRET);
        failure.setStackTrace(huge);
        Files.writeString(work.resolve("bounded.json"), DiagnosticJson.encode(error(SanitizedFailure.capture(failure), Map.of())),
            StandardCharsets.UTF_8);
        require(json.indexOf("\"build\"") < json.indexOf("\"gpu_name\""), "stable context key order");
    }

    private static void storeRetention() throws IOException {
        Path directory = Files.createDirectories(work.resolve("retention"));
        var store = new DiagnosticReportStore(directory, 1);
        var older = manual(Map.of("release", "older"), EMPTY_TIMELINE);
        Path oldPath = store.write(older);
        // A deterministic clock-skew case exercises the same missing preference
        // for the new destination as equal/coarse filesystem modification times.
        Files.setLastModifiedTime(oldPath, FileTime.from(Instant.parse("2100-01-01T00:00:00Z")));
        var newer = manual(Map.of("release", "newer"), EMPTY_TIMELINE);
        byte[] expected = DiagnosticJson.encode(newer).getBytes(StandardCharsets.UTF_8);
        Path newPath = store.write(newer, expected);
        require(Files.isRegularFile(newPath), "retention must preserve the report just published");
        require(Arrays.equals(expected, Files.readAllBytes(newPath)), "new report bytes survive retention");
        require(!Files.exists(oldPath), "older report removed at retention cap");
        equal(1, regularReports(directory), "retention cap");

        Path boundedDirectory = Files.createDirectories(work.resolve("retention-many"));
        var bounded = new DiagnosticReportStore(boundedDirectory, 3);
        for (int i = 0; i < 8; i++) {
            Path destination = bounded.write(manual(Map.of(), EMPTY_TIMELINE));
            require(Files.exists(destination), "every write returns a retained report");
            require(regularReports(boundedDirectory) <= 3, "retention remains bounded");
            try (var files = Files.list(boundedDirectory)) {
                for (Path file : files.toList())
                    Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2100-01-01T00:00:00Z")));
            }
        }
        illegal(() -> new DiagnosticReportStore(directory, 0));
        illegal(() -> new DiagnosticReportStore(directory, 129));
    }

    private static void storeBytes() throws IOException {
        Path directory = Files.createDirectories(work.resolve("bytes"));
        var store = new DiagnosticReportStore(directory, 3);
        var report = manual(Map.of("release", "Unicode Ω 中 🧪"), EMPTY_TIMELINE);
        byte[] expected = DiagnosticJson.encode(report).getBytes(StandardCharsets.UTF_8);
        Path destination = store.write(report, expected);
        require(Arrays.equals(expected, Files.readAllBytes(destination)), "published UTF-8 bytes must match input");
        equal(0, temporaryReports(directory), "successful publication leaves no temporary file");

        byte[] atLimit = new byte[DiagnosticJson.MAX_BYTES];
        Arrays.fill(atLimit, (byte) ' ');
        atLimit[0] = '{';
        atLimit[1] = '}';
        Path exact = store.write(manual(Map.of(), EMPTY_TIMELINE), atLimit);
        equal(DiagnosticJson.MAX_BYTES, Files.size(exact), "inclusive byte limit");
        var rejected = manual(Map.of(), EMPTY_TIMELINE);
        ioFailure(() -> store.write(rejected, new byte[DiagnosticJson.MAX_BYTES + 1]));
        require(!Files.exists(directory.resolve("incident-" + rejected.id() + ".json")), "oversized report never published");
        require(Arrays.equals(expected, Files.readAllBytes(destination)), "rejection preserves prior report");
        equal(0, temporaryReports(directory), "rejection leaves no temporary file");
    }

    private static void storeFailureCleanup() throws IOException {
        Path directory = Files.createDirectories(work.resolve("failed-write"));
        var store = new DiagnosticReportStore(directory, 2);
        var report = manual(Map.of(), EMPTY_TIMELINE);
        Path blocked = Files.createDirectories(directory.resolve("incident-" + report.id() + ".json"));
        Files.writeString(blocked.resolve("keep.txt"), "keep", StandardCharsets.UTF_8);
        ioFailure(() -> store.write(report));
        require(Files.isDirectory(blocked), "failed move must preserve existing destination");
        equal("keep", Files.readString(blocked.resolve("keep.txt")), "existing directory content preserved");
        equal(0, temporaryReports(directory), "failed publication cleans temporary file");
    }

    private static void storeClear() throws IOException {
        Path directory = Files.createDirectories(work.resolve("clear"));
        Path unrelated = Files.writeString(directory.resolve("notes.txt"), "keep", StandardCharsets.UTF_8);
        Path malformed = Files.writeString(directory.resolve("incident-not-a-report.json"), "keep", StandardCharsets.UTF_8);
        var store = new DiagnosticReportStore(directory, 2);
        Path report = store.write(manual(Map.of(), EMPTY_TIMELINE));
        store.clear();
        require(!Files.exists(report), "clear removes retained report");
        require(Files.exists(unrelated) && Files.exists(malformed), "clear preserves unrelated files");
        new DiagnosticReportStore(work.resolve("missing-store"), 1).clear();
    }

    private static void settingsDefaults() throws IOException {
        Path path = work.resolve("settings/client-diagnostics.properties");
        var defaults = ClientDiagnosticsSettings.load(path);
        require(defaults.mode() == ClientDiagnosticsSettings.Mode.LOCAL, "missing settings default to local");
        require(!defaults.mode().remote(), "missing settings do not authorize network");
        equal("", defaults.sentryDsn(), "default destination empty");
        require(Files.isRegularFile(path), "defaults persisted");

        String dsn = "https://publickey@example.invalid/123";
        Files.writeString(path, "sentryDsn=" + dsn + "\n", StandardCharsets.ISO_8859_1);
        var dsnOnly = ClientDiagnosticsSettings.load(path);
        require(dsnOnly.mode() == ClientDiagnosticsSettings.Mode.LOCAL && !dsnOnly.mode().remote(), "DSN alone is not consent");
        equal(dsn, dsnOnly.sentryDsn(), "destination preserved");
        for (var mode : ClientDiagnosticsSettings.Mode.values()) {
            var settings = dsnOnly.withMode(mode);
            settings.save(path);
            equal(settings, ClientDiagnosticsSettings.load(path), "mode round trip");
        }
        require(!ClientDiagnosticsSettings.Mode.OFF.remote() && !ClientDiagnosticsSettings.Mode.LOCAL.remote(), "local modes exclude network");
        require(ClientDiagnosticsSettings.Mode.ERRORS.remote() && ClientDiagnosticsSettings.Mode.DIAGNOSTICS.remote(), "remote modes explicit");
        Files.writeString(path, "mode=unknown\nsentryDsn=" + dsn + "\n", StandardCharsets.ISO_8859_1);
        illegal(() -> loadUnchecked(path));
        equal(0, temporaryReports(path.getParent()), "settings writes clean temporary files");
    }

    private static void dsnValidation() {
        var mode = ClientDiagnosticsSettings.Mode.LOCAL;
        equal("", new ClientDiagnosticsSettings(mode, null).sentryDsn(), "null destination normalized");
        equal("https://abc123@example.invalid/prefix/123", new ClientDiagnosticsSettings(mode,
            "  https://abc123@example.invalid/prefix/123  ").sentryDsn(), "validated destination normalized");
        for (String dsn : List.of("https://key@example.invalid:1/123",
                "https://key@example.invalid:443/prefix/123",
                "https://key@example.invalid:65535/prefix_one/prefix-two/123"))
            equal(dsn, new ClientDiagnosticsSettings(mode, dsn).sentryDsn(), "valid HTTPS port and path prefix");
        for (String dsn : List.of(
                "http://key@example.invalid/1", "https://example.invalid/1",
                "https://key:secret@example.invalid/1", "https://key@example.invalid/project",
                "https://k%65y@example.invalid/1", "https://key@example.invalid/%31",
                "https://key@example.invalid/pre%66ix/1", "https://key@example.invalid:/1",
                "https://key@example.invalid:0/1", "https://key@example.invalid:65536/1",
                "https://key@example.invalid:-1/1", "https://key@example.invalid:2147483648/1",
                "https://key@example.invalid/1?secret=value", "https://key@example.invalid/1#fragment",
                "https://key@example.invalid/", "file:///private/report", "not a URI"))
            illegal(() -> new ClientDiagnosticsSettings(mode, dsn));
    }

    private static ClientDiagnosticsSettings loadUnchecked(Path path) {
        try { return ClientDiagnosticsSettings.load(path); }
        catch (IOException failure) { throw new AssertionError("unexpected settings I/O failure", failure); }
    }

    private static Throwable withFrame(Throwable failure, String method, String source, int line) {
        failure.setStackTrace(new StackTraceElement[] {new StackTraceElement("net.methanium.veiled.Safe", method, source, line)});
        return failure;
    }

    private static DiagnosticReport error(SanitizedFailure failure, Map<String, String> context) {
        return new DiagnosticReport(id(), SESSION, 0, 0, DiagnosticReport.Kind.ERROR,
            DiagnosticFailurePoint.VOICE_SOLVER, failure, 0, 0, context, EMPTY_TIMELINE);
    }

    private static DiagnosticReport manual(Map<String, String> context, ClientFlightRecorder.Snapshot timeline) {
        return new DiagnosticReport(id(), SESSION, 0, 0, DiagnosticReport.Kind.MANUAL,
            null, null, 0, 0, context, timeline);
    }

    private static UUID id() { return new UUID(0, ++nextId); }

    private static long regularReports(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().matches("incident-[a-f0-9-]{36}\\.json")).count();
        }
    }

    private static long temporaryReports(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".tmp")).count();
        }
    }

    @FunctionalInterface private interface Check { void run() throws Exception; }

    private static void run(String name, Check check) throws Exception {
        try {
            check.run();
            passed++;
        } catch (AssertionError failure) {
            throw new AssertionError(name, failure);
        }
    }

    private static void equal(long expected, long actual, String message) {
        if (expected != actual) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual))
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void illegal(Runnable operation) {
        try { operation.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid input was accepted");
    }

    private static void unsupported(Runnable operation) {
        try { operation.run(); }
        catch (UnsupportedOperationException expected) { return; }
        throw new AssertionError("owned collection was mutable");
    }

    private static void ioFailure(Check operation) {
        try { operation.run(); }
        catch (IOException expected) { return; }
        catch (Exception unexpected) { throw new AssertionError("unexpected failure type", unexpected); }
        throw new AssertionError("expected I/O failure did not occur");
    }

    private static final class MessageTrapException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        @Override public String getMessage() { throw new AssertionError("message getter must not be called"); }
        @Override public String getLocalizedMessage() { throw new AssertionError("localized message must not be called"); }
        @Override public String toString() { throw new AssertionError("Throwable.toString must not be called"); }
    }
}
