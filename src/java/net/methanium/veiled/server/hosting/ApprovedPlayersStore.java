package net.methanium.veiled.server.hosting;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class ApprovedPlayersStore {
    private ApprovedPlayersStore() {}
    public static Set<UUID> load(Path profile) throws IOException {
        Path file=profile.resolve("approved-players.json"); if (!Files.exists(file)) return Set.of();
        var object=StrictJson.read(file,64*1024);
        if (!object.keySet().equals(Set.of("approvedPlayers")) || !object.get("approvedPlayers").isJsonArray()) throw new IOException("Invalid approved player list");
        var array=object.getAsJsonArray("approvedPlayers"); if (array.size()>1024) throw new IOException("Approved player limit");
        var players=new HashSet<UUID>();
        try {
            for (var value : array) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !players.add(UUID.fromString(value.getAsString()))) throw new IOException("Invalid or duplicate approved account");
            }
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid approved account UUID",invalid); }
        return Set.copyOf(players);
    }
    public static void save(Path profile,Set<UUID> players) throws IOException {
        if (players.size()>1024) throw new IOException("Approved player limit");
        DurableFiles.createDirectories(profile); var object=new JsonObject(); var array=new JsonArray();
        players.stream().map(UUID::toString).sorted().forEach(array::add); object.add("approvedPlayers",array);
        Path temporary=Files.createTempFile(profile,".approved-", ".part");
        try { Files.writeString(temporary,StrictJson.GSON.toJson(object)); DurableFiles.replace(temporary,profile.resolve("approved-players.json")); }
        finally { Files.deleteIfExists(temporary); }
    }
}
