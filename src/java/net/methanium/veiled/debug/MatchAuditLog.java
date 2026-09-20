package net.methanium.veiled.debug;

import java.util.ArrayList;
import java.util.List;

public final class MatchAuditLog {
    private final List<String> entries =
        new ArrayList<>();

    public void record(
        String type,
        String data
    ) {
        entries.add(
            type + ": " + data
        );
    }

    public List<String> entries() {
        return List.copyOf(entries);
    }
}