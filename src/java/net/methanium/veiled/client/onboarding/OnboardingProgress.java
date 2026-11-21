package net.methanium.veiled.client.onboarding;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.client.onboarding.model.OnboardingCatalog.PracticePolicy;
import net.minecraft.client.Minecraft;

final class OnboardingProgress {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        var thread = new Thread(r, "veiled-onboarding-progress");
        thread.setDaemon(true);
        return thread;
    });
    private JsonObject document = new JsonObject();
    private JsonObject topics = new JsonObject();
    private JsonObject preferences = new JsonObject();
    private Path path;
    private boolean loaded;
    private boolean writable;
    private boolean writing;
    private boolean resetting;
    private boolean resetFailed;
    private record Write(Path path, String document) {}
    private Write pending;
    private long generation;
    private boolean closing;
    private Throwable lastWriteFailure;

    enum Status { LOADING, READY, READ_ONLY, SAVING, RETRY_PENDING }

    synchronized Status status() {
        if (!loaded || resetting) return Status.LOADING;
        if (!writable) return Status.READ_ONLY;
        if (writing) return Status.SAVING;
        return pending == null ? Status.READY : Status.RETRY_PENDING;
    }

    void load(Minecraft client) {
        if (closing) return;
        Path next = FabricLoader.getInstance().getConfigDir().resolve("veiled/onboarding")
            .resolve(client.getUser().getProfileId() + ".json");
        if (next.equals(path)) return;
        long owner = ++generation;
        loaded = false;
        writable = false;
        resetting = false;
        path = next;
        worker.execute(() -> {
            JsonObject result = new JsonObject();
            boolean canWrite = true;
            try {
                if (Files.exists(next)) {
                    if (Files.size(next) > 262144) throw new IllegalArgumentException("Progress file is too large");
                    result = JsonParser.parseString(Files.readString(next, StandardCharsets.UTF_8)).getAsJsonObject();
                    if (!result.has("schemaVersion") || result.get("schemaVersion").getAsInt() != 1
                            || !result.has("topics") || !result.get("topics").isJsonObject()) canWrite = false;
                } else {
                    result.addProperty("schemaVersion", 1);
                    result.add("topics", new JsonObject());
                }
            } catch (Exception failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not load onboarding progress; keeping the original file", failure);
                canWrite = false;
            }
            JsonObject loadedDocument = result;
            boolean loadedWritable = canWrite;
            client.execute(() -> {
                if (closing || owner != generation) return;
                document = loadedDocument;
                topics = document.has("topics") && document.get("topics").isJsonObject()
                    ? document.getAsJsonObject("topics") : new JsonObject();
                preferences = document.has("preferences") && document.get("preferences").isJsonObject()
                    ? document.getAsJsonObject("preferences") : new JsonObject();
                writable = loadedWritable;
                loaded = true;
            });
        });
    }

    boolean loaded() { return loaded && !resetting; }
    boolean resetFailed() { return resetFailed; }

    boolean preference(String name) {
        try { return !preferences.has(name) || preferences.get(name).getAsBoolean(); }
        catch (RuntimeException ignored) { return true; }
    }

    void preference(String name, boolean value) {
        if (!loaded() || closing) return;
        preferences.addProperty(name, value);
        document.add("preferences", preferences);
        save();
    }

    boolean covered(String clip) {
        var topic = OnboardingTracks.catalog().topicForClip(clip);
        if (topic == null) return false;
        return version(topic.id(), "presentedVersion") >= topic.version()
            || version(topic.id(), "dismissedVersion") >= topic.version()
            || version(topic.id(), "acknowledgedVersion") >= topic.version()
            || topic.practicePolicy() == PracticePolicy.LOCAL_NAVIGATION_MAY_SUPPRESS && practised(clip);
    }

    void presented(String clip) { update(clip, "presentedVersion"); }
    void dismissed(String clip) { update(clip, "dismissedVersion"); }
    void acknowledge(String clip) { update(clip, "acknowledgedVersion"); }
    void practise(String clip) { update(clip, "practisedVersion"); }

    boolean practised(String clip) {
        var topic = OnboardingTracks.catalog().topicForClip(clip);
        return topic != null && version(topic.id(), "practisedVersion") >= topic.version();
    }

    private int version(String id, String field) {
        try {
            var saved = topics.getAsJsonObject(id);
            if (saved == null || !saved.has(field) || !saved.get(field).isJsonPrimitive()
                    || !saved.get(field).getAsJsonPrimitive().isNumber()) return 0;
            return Math.max(0, saved.get(field).getAsBigDecimal().intValueExact());
        } catch (RuntimeException malformed) {
            return 0;
        }
    }

    private void update(String clip, String field) {
        var definition = OnboardingTracks.catalog().topicForClip(clip);
        if (!loaded() || definition == null || version(definition.id(), field) >= definition.version()) return;
        String id = definition.id();
        var topic = topics.has(id) && topics.get(id).isJsonObject() ? topics.getAsJsonObject(id) : new JsonObject();
        topic.addProperty(field, definition.version());
        topics.add(id, topic);
        document.add("topics", topics);
        save();
    }

    private void save() {
        if (!writable || resetting || closing) return;
        synchronized (this) {
            pending = new Write(path, document.toString());
            startWrite();
        }
    }

    private void startWrite() {
        if (writing || pending == null) return;
        writing = true;
        worker.execute(() -> {
            while (true) {
                Write snapshot;
                synchronized (this) {
                    snapshot = pending;
                    pending = null;
                    if (snapshot == null) {
                        writing = false;
                        return;
                    }
                }
                try {
                    write(snapshot);
                    synchronized (this) { lastWriteFailure = null; }
                } catch (Exception failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Could not save onboarding progress", failure);
                    synchronized (this) {
                        if (pending == null) pending = snapshot;
                        lastWriteFailure = failure;
                        writing = false;
                    }
                    return;
                }
            }
        });
    }

    private static void write(Write snapshot) throws java.io.IOException {
        Path destination = snapshot.path();
        Files.createDirectories(destination.getParent());
        Path temp = Files.createTempFile(destination.getParent(), "onboarding-", ".tmp");
        try {
            Files.writeString(temp, snapshot.document(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void reset(Minecraft client) {
        if (!loaded() || closing) return;
        resetting = true;
        resetFailed = false;
        long owner = ++generation;
        Path destination = path;
        var replacement = new JsonObject();
        replacement.addProperty("schemaVersion", 1);
        replacement.add("preferences", preferences.deepCopy());
        replacement.add("topics", new JsonObject());
        worker.execute(() -> {
            boolean archived = false;
            Path backup = null;
            try {
                if (Files.exists(destination)) {
                    backup = Files.createTempFile(destination.getParent(), "onboarding-backup-", ".json");
                    Files.copy(destination, backup, StandardCopyOption.REPLACE_EXISTING);
                }
                write(new Write(destination, replacement.toString()));
                synchronized (this) {
                    if (pending != null && pending.path().equals(destination)) pending = null;
                    lastWriteFailure = null;
                }
                archived = true;
            } catch (Exception failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not archive onboarding progress", failure);
            }
            boolean success = archived;
            client.execute(() -> {
                if (closing || owner != generation) return;
                resetFailed = !success;
                if (success) {
                    document = replacement;
                    topics = replacement.getAsJsonObject("topics");
                    preferences = replacement.getAsJsonObject("preferences");
                    writable = true;
                }
                resetting = false;
            });
        });
    }

    void retry() {
        synchronized (this) { if (!resetting && !worker.isShutdown()) startWrite(); }
    }

    synchronized CompletableFuture<Void> quiesce() {
        closing = true;
        generation++;
        if (!resetting) startWrite();
        worker.shutdown();
        return CompletableFuture.runAsync(() -> {
            try { worker.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new CompletionException(interrupted);
            }
            synchronized (this) {
                if (pending != null) throw new CompletionException("Onboarding progress was not saved", lastWriteFailure);
            }
        });
    }
}
