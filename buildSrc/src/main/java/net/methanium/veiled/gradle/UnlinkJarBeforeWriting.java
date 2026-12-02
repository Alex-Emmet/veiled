package net.methanium.veiled.gradle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import org.gradle.api.Action;
import org.gradle.api.Task;
import org.gradle.api.tasks.bundling.Jar;

public final class UnlinkJarBeforeWriting implements Action<Task> {
    @Override
    public void execute(Task task) {
        var archive = ((Jar) task).getArchiveFile().get().getAsFile().toPath();
        if (!archive.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }

        // Unlink before Gradle writes so running JVMs retain the bytes of the JAR they opened.
        try {
            Files.deleteIfExists(archive);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not unlink " + archive, failure);
        }
    }
}
