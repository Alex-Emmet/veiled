package net.methanium.veiled.client.onboarding;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

final class OnboardingTracks {
    private record Caption(String textKey, List<String> bindings) {}
    private record Reload(long generation, ResourceManager resources) {}
    private static final Object lock = new Object();
    private static final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "veiled-onboarding-tracks");
        thread.setDaemon(true);
        return thread;
    });
    private static Map<String, Map<String, Caption>> tracks = Map.of();
    private static volatile long generation;
    private static Reload pending;
    private static boolean running;
    private static boolean closed;

    private OnboardingTracks() {}

    static void register() {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public net.minecraft.resources.Identifier getFabricId() { return Veiled.id("onboarding_tracks"); }
            @Override public void onResourceManagerReload(ResourceManager resources) {
                synchronized (lock) {
                    if (closed) return;
                    pending = new Reload(++generation, resources);
                    if (!running) {
                        running = true;
                        worker.execute(OnboardingTracks::drain);
                    }
                }
            }
        });
    }

    private static void drain() {
        while (true) {
            Reload request;
            synchronized (lock) {
                request = pending;
                pending = null;
                if (request == null) { running = false; return; }
            }
            try {
                var topics = readCatalogue(request.resources());
                var loaded = Map.of("en_us", read(request.resources(), "en_us"), "de_de", read(request.resources(), "de_de"));
                if (loaded.values().stream().anyMatch(track -> !track.keySet().equals(topics)))
                    throw new IllegalArgumentException("Onboarding tracks do not match the catalogue");
                Minecraft.getInstance().execute(() -> { if (generation == request.generation()) tracks = loaded; });
            } catch (Exception failure) {
                if (generation == request.generation())
                    Veiled.LOGGER.warn("Could not load onboarding tracks; retaining the previous tracks", failure);
            }
        }
    }

    private static java.util.Set<String> readCatalogue(ResourceManager resources) throws Exception {
        var root = readJson(resources, "onboarding/catalog.json");
        if (root.get("schemaVersion").getAsInt() != 1) throw new IllegalArgumentException("Unsupported onboarding catalogue");
        var topics = root.getAsJsonObject("topics");
        if (topics.size() > 256) throw new IllegalArgumentException("Too many onboarding topics");
        var clips = new java.util.HashSet<String>();
        for (var entry : topics.entrySet()) {
            var definition = entry.getValue().getAsJsonObject();
            String policy = definition.get("practicePolicy").getAsString();
            if (!entry.getKey().matches("[a-z_]+(?:\\.[a-z_]+)+") || definition.get("version").getAsInt() != 1
                    || !List.of("PRESENTATION_OR_DISMISSAL", "LOCAL_NAVIGATION_MAY_SUPPRESS").contains(policy))
                throw new IllegalArgumentException("Invalid onboarding topic");
            clips.add(entry.getKey());
        }
        for (var entry : root.getAsJsonObject("clips").entrySet()) {
            String coverage = entry.getValue().getAsJsonObject().get("coverage").getAsString();
            if (!entry.getKey().matches("[a-z_]+(?:\\.[a-z_]+)+") || !topics.has(coverage) || !clips.add(entry.getKey()))
                throw new IllegalArgumentException("Invalid onboarding clip coverage");
        }
        return java.util.Set.copyOf(clips);
    }

    private static Map<String, Caption> read(ResourceManager resources, String locale) throws Exception {
        var root = readJson(resources, "onboarding/tracks/" + locale + ".json");
        if (root.get("schemaVersion").getAsInt() != 1 || !locale.equals(root.get("locale").getAsString()))
            throw new IllegalArgumentException("Unsupported onboarding track");
        var clips = root.getAsJsonObject("clips");
        if (clips.size() > 256) throw new IllegalArgumentException("Too many onboarding clips");
        var result = new HashMap<String, Caption>();
        for (var entry : clips.entrySet()) {
            if (!entry.getKey().matches("[a-z_]+(?:\\.[a-z_]+)+")) throw new IllegalArgumentException("Invalid clip ID");
            var segments = entry.getValue().getAsJsonObject().getAsJsonArray("segments");
            if (segments.size() != 1) throw new IllegalArgumentException("Unsupported onboarding segments");
            var segment = segments.get(0).getAsJsonObject();
            if (!"instruction".equals(segment.get("id").getAsString())) throw new IllegalArgumentException("Invalid segment ID");
            if (!segment.get("sound").isJsonNull() || !segment.get("timing").isJsonNull())
                throw new IllegalArgumentException("Recorded onboarding tracks are not supported yet");
            String key = segment.get("textKey").getAsString();
            if (!key.equals("onboarding.veiled." + entry.getKey())) throw new IllegalArgumentException("Invalid caption key");
            var bindings = new ArrayList<String>();
            var arguments = segment.getAsJsonArray("bindingArguments");
            if (arguments.size() > 4) throw new IllegalArgumentException("Too many caption bindings");
            for (var binding : arguments) {
                String name = binding.getAsString();
                if (!List.of("BOOK", "INVENTORY", "HAND", "POINT", "ATTACK", "MAP", "SHOP", "OBSERVER", "DROP", "SNEAK").contains(name))
                    throw new IllegalArgumentException("Invalid caption binding");
                bindings.add(name);
            }
            result.put(entry.getKey(), new Caption(key, List.copyOf(bindings)));
        }
        return Map.copyOf(result);
    }

    private static com.google.gson.JsonObject readJson(ResourceManager resources, String path) throws Exception {
        var resource = resources.getResource(Veiled.id(path)).orElseThrow();
        try (var stream = resource.open()) {
            byte[] bytes = stream.readNBytes(262145);
            if (bytes.length > 262144) throw new IllegalArgumentException("Onboarding resource is too large");
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    static net.minecraft.network.chat.MutableComponent caption(String clip, Minecraft client) {
        var locale = client.getLanguageManager().getSelected();
        var track = tracks.getOrDefault(locale, tracks.getOrDefault("en_us", Map.of()));
        var caption = track.get(clip);
        if (caption == null) return null;
        Object[] args = caption.bindings().stream().map(binding -> switch (binding) {
            case "BOOK" -> VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage();
            case "INVENTORY" -> client.options.keyInventory.getTranslatedKeyMessage();
            case "HAND" -> VeiledKeyMappings.TOGGLE_HAND.getTranslatedKeyMessage();
            case "POINT" -> VeiledKeyMappings.pointingKeyLabel();
            case "ATTACK" -> client.options.keyAttack.getTranslatedKeyMessage();
            case "MAP" -> VeiledKeyMappings.OPEN_MAP.getTranslatedKeyMessage();
            case "SHOP" -> VeiledKeyMappings.OPEN_SHOP.getTranslatedKeyMessage();
            case "OBSERVER" -> VeiledKeyMappings.OPEN_OBSERVER_OVERVIEW.getTranslatedKeyMessage();
            case "DROP" -> client.options.keyDrop.getTranslatedKeyMessage();
            case "SNEAK" -> client.options.keyShift.getTranslatedKeyMessage();
            default -> Component.empty();
        }).toArray();
        return Component.translatable(caption.textKey(), args);
    }

    static net.minecraft.network.chat.MutableComponent text(String clip, Minecraft client) {
        var loaded = caption(clip, client);
        if (loaded != null && !clip.equals("notebook.write")) return loaded;
        return switch (clip) {
            case "book.open" -> Component.translatable("onboarding.veiled." + clip, VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage());
            case "inventory.open", "night.open_inventory" -> Component.translatable("onboarding.veiled." + clip, client.options.keyInventory.getTranslatedKeyMessage());
            case "vote.basics", "meeting.early_end" -> Component.translatable("onboarding.veiled." + clip, VeiledKeyMappings.TOGGLE_HAND.getTranslatedKeyMessage());
            case "map.read" -> Component.translatable("onboarding.veiled." + clip, VeiledKeyMappings.OPEN_MAP.getTranslatedKeyMessage());
            case "shop.open" -> Component.translatable("onboarding.veiled." + clip, VeiledKeyMappings.OPEN_SHOP.getTranslatedKeyMessage());
            case "observer.enter" -> Component.translatable("onboarding.veiled." + clip,
                VeiledKeyMappings.OPEN_BOOK_AND_LETTER.getTranslatedKeyMessage(), VeiledKeyMappings.OPEN_OBSERVER_OVERVIEW.getTranslatedKeyMessage());
            case "item.pickup", "item.throw" -> Component.translatable("onboarding.veiled." + clip, client.options.keyDrop.getTranslatedKeyMessage());
            case "observer.portal" -> Component.translatable("onboarding.veiled." + clip, client.options.keyShift.getTranslatedKeyMessage());
            case "meeting.nominate" -> Component.translatable("onboarding.veiled." + clip,
                VeiledKeyMappings.pointingKeyLabel(), client.options.keyAttack.getTranslatedKeyMessage());
            case "notebook.write" -> {
                var caption = Component.translatable("onboarding.veiled." + clip);
                if (client.gui.screen() instanceof net.methanium.veiled.client.screen.notebook.NotebookScreen notebook)
                    caption.append(" ").append(notebook.onboardingTearAction());
                yield caption;
            }
            default -> Component.translatable("onboarding.veiled." + clip);
        };
    }

    static void close() {
        synchronized (lock) { closed = true; pending = null; generation++; }
        worker.shutdownNow();
    }
}
