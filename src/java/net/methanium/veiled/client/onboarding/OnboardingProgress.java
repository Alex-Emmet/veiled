package net.methanium.veiled.client.onboarding;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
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
    private String pending;

    void load(Minecraft client) {
        path = FabricLoader.getInstance().getConfigDir().resolve("veiled/onboarding")
            .resolve(client.getUser().getProfileId() + ".json");
        worker.execute(() -> {
            JsonObject result = new JsonObject();
            boolean canWrite = true;
            try {
                if (Files.exists(path)) {
                    if (Files.size(path) > 262144) throw new IllegalArgumentException("Progress file is too large");
                    result = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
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
        if (!loaded) return;
        preferences.addProperty(name, value);
        document.add("preferences", preferences);
        save();
    }

    boolean covered(String id) {
        if (id.equals("night.open_inventory")) id = "inventory.open";
        try {
            if (!topics.has(id) || !topics.get(id).isJsonObject()) return false;
            var topic = topics.getAsJsonObject(id);
            return topic.has("presentedVersion") && topic.get("presentedVersion").getAsInt() >= 1
                || topic.has("dismissedVersion") && topic.get("dismissedVersion").getAsInt() >= 1
                || (id.equals("book.open") || id.equals("inventory.open")) && topic.has("practisedVersion") && topic.get("practisedVersion").getAsInt() >= 1;
        } catch (RuntimeException ignored) { return false; }
    }

    void complete(String id, boolean dismissed) {
        if (id.equals("night.open_inventory")) id = "inventory.open";
        update(id, dismissed ? "dismissedVersion" : "presentedVersion");
    }

    void practise(String id) { update(id, "practisedVersion"); }

    boolean practised(String id) {
        try {
            return topics.has(id) && topics.get(id).isJsonObject() && topics.getAsJsonObject(id).has("practisedVersion")
                && topics.getAsJsonObject(id).get("practisedVersion").getAsInt() >= 1;
        } catch (RuntimeException ignored) { return false; }
    }

    private void update(String id, String field) {
        var topic = topics.has(id) && topics.get(id).isJsonObject() ? topics.getAsJsonObject(id) : new JsonObject();
        topic.addProperty(field, 1);
        topics.add(id, topic);
        document.add("topics", topics);
        save();
    }

    private void save() {
        if (!writable || resetting) return;
        synchronized (this) {
            pending = document.toString();
            startWrite();
        }
    }

    private void startWrite() {
        if (writing || pending == null) return;
        writing = true;
        worker.execute(() -> {
            while (true) {
                String snapshot;
                synchronized (this) {
                    snapshot = pending;
                    pending = null;
                    if (snapshot == null) { writing = false; return; }
                }
            boolean saved = false;
            try {
                Files.createDirectories(path.getParent());
                Path temp = Files.createTempFile(path.getParent(), "onboarding-", ".tmp");
                try {
                    Files.writeString(temp, snapshot, StandardCharsets.UTF_8);
                    try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                    catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                    }
                    saved = true;
                } finally { Files.deleteIfExists(temp); }
            } catch (Exception failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not save onboarding progress", failure);
            }
                if (!saved) {
                    synchronized (this) {
                        if (pending == null) pending = snapshot;
                        writing = false;
                    }
                    return;
                }
            }
        });
    }

    void reset(Minecraft client) {
        if (!loaded || resetting || worker.isShutdown()) return;
        resetting = true;
        resetFailed = false;
        worker.execute(() -> {
            boolean archived = true;
            try {
                if (Files.exists(path)) {
                    Path backup = Files.createTempFile(path.getParent(), "onboarding-backup-", ".json");
                    try { Files.move(path, backup, StandardCopyOption.REPLACE_EXISTING); }
                    catch (Exception failure) { Files.deleteIfExists(backup); throw failure; }
                }
            } catch (Exception failure) {
                archived = false;
                net.methanium.veiled.Veiled.LOGGER.warn("Could not archive onboarding progress", failure);
            }
            boolean success = archived;
            client.execute(() -> {
                resetFailed = !success;
                if (success) {
                    synchronized (this) { pending = null; }
                    topics = new JsonObject();
                    document = new JsonObject();
                    document.addProperty("schemaVersion", 1);
                    document.add("preferences", preferences);
                    document.add("topics", topics);
                    writable = true;
                }
                resetting = false;
                if (success && !worker.isShutdown()) save();
            });
        });
    }

    void retry() {
        synchronized (this) { if (!resetting && !worker.isShutdown()) startWrite(); }
    }

    void close() {
        worker.shutdown();
        try { worker.awaitTermination(2, TimeUnit.SECONDS); }
        catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
