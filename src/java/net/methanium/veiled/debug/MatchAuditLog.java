package net.methanium.veiled.debug;

import java.util.ArrayList;
import java.util.List;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.google.gson.Gson;

public final class MatchAuditLog {
    private final List<AuditEntry> entries =
        new ArrayList<>();

    public void record(long tick, int round, net.methanium.veiled.game.MatchPhase phase, String type, String data) {
        entries.add(new AuditEntry(tick, round, phase == null ? "NONE" : phase.name(), type, data));
    }

    public List<AuditEntry> entries() {
        return List.copyOf(entries);
    }

    public void save(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null) Files.createDirectories(parent);
        Gson gson = new Gson();
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            for (AuditEntry entry : entries) {
                writer.write(gson.toJson(entry));
                writer.newLine();
            }
        }
    }
}
