package net.methanium.veiled.server.hosting;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.methanium.veiled.hosting.GuestAccess;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class GuestAccessStore {
    private static final String FILE = "guest-access.json";

    private GuestAccessStore() {}

    public static GuestAccess load(Path profile) {
        Path file = profile.resolve(FILE);
        if (!Files.exists(file)) return GuestAccess.DEFAULT;
        try {
            var object = StrictJson.read(file, 4096);
            if (!object.keySet().equals(Set.of("online", "admission", "rememberApproved", "allowOfflineAccounts")))
                throw new IOException("Invalid guest access fields");
            return new GuestAccess(flag(object, "online"), AdmissionPolicy.valueOf(object.get("admission").getAsString()),
                flag(object, "rememberApproved"), flag(object, "allowOfflineAccounts"));
        } catch (IOException | RuntimeException damaged) {
            // Unreadable settings must not open the lobby further than the host chose.
            net.methanium.veiled.Veiled.LOGGER.warn("Saved guest access could not be read; using closed defaults", damaged);
            return GuestAccess.DEFAULT.withOnline(false).withRememberApproved(false);
        }
    }

    private static boolean flag(JsonObject object, String name) throws IOException {
        var value = object.get(name);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException("Invalid guest access flag: " + name);
        return value.getAsBoolean();
    }

    public static void save(Path profile, GuestAccess access) throws IOException {
        var object = new JsonObject();
        object.addProperty("online", access.online());
        object.addProperty("admission", access.admission().name());
        object.addProperty("rememberApproved", access.rememberApproved());
        object.addProperty("allowOfflineAccounts", access.allowOfflineAccounts());

        DurableFiles.createDirectories(profile);
        Path temporary = Files.createTempFile(profile, ".guest-access-", ".part");
        try {
            Files.writeString(temporary, StrictJson.GSON.toJson(object));
            DurableFiles.replace(temporary, profile.resolve(FILE));
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
