package net.methanium.veiled.journal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** A rendered narrative that can be retried after match shutdown. */
public record PendingNarrativeWrite(Path path, String text) {
    public void save() throws IOException {
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
}
