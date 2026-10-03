package net.methanium.veiled.game;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

record PendingNarrativeWrite(Path path, String text) {
    void save() throws IOException {
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }
}
