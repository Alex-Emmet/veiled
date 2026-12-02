package net.methanium.veiled.gradle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.gradle.api.tasks.bundling.Jar;
import org.gradle.api.tasks.bundling.ZipEntryCompression;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ProjectJarTest {
    @TempDir
    Path directory;

    @DisabledOnOs(OS.WINDOWS)
    @Test void openJarRemainsReadableAfterRebuild() throws IOException {
        var project = ProjectBuilder.builder().withProjectDir(directory.toFile()).build();
        var jar = project.getTasks().register("jar", Jar.class).get();
        jar.getDestinationDirectory().set(directory.toFile());
        jar.getArchiveFileName().set("engine.jar");
        jar.setEntryCompression(ZipEntryCompression.STORED);
        jar.doFirst(new UnlinkJarBeforeWriting());
        var padding = Files.write(directory.resolve("padding"), new byte[1]);
        var entry = Files.writeString(directory.resolve("entry"), "original");
        jar.from(padding.toFile(), entry.toFile());

        jar.getActions().forEach(action -> action.execute(jar));
        var archive = jar.getArchiveFile().get().getAsFile();
        try (var original = new JarFile(archive)) {
            Files.write(padding, new byte[4096]);
            Files.writeString(entry, "rebuilt");
            jar.getActions().forEach(action -> action.execute(jar));

            assertEquals("original", readEntry(original));
            try (var rebuilt = new JarFile(archive)) {
                assertEquals("rebuilt", readEntry(rebuilt));
            }
        }
    }

    private static String readEntry(JarFile archive) throws IOException {
        try (var input = archive.getInputStream(archive.getJarEntry("entry"))) {
            return new String(input.readAllBytes(), UTF_8);
        }
    }
}
