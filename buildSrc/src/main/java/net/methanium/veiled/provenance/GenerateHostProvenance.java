package net.methanium.veiled.provenance;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Objects;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

public abstract class GenerateHostProvenance extends DefaultTask {
    @Nested public abstract ListProperty<ManifestFileInput> getManifestFiles();
    @Input public abstract MapProperty<String, String> getPublicFacts();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        var rows = new ArrayList<HostManifest.Input>();
        for (ManifestFileInput input : getManifestFiles().get()) rows.add(hash(input));
        byte[] bytes = HostManifest.encode(getPublicFacts().get(), rows);
        var output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        Files.write(output.resolve("veiled-host-build.manifest"), bytes);
        Files.writeString(output.resolve("veiled-host-build.properties"), "fingerprint=" + HostManifest.fingerprint(bytes) + "\n");
    }

    private static HostManifest.Input hash(ManifestFileInput input) throws IOException {
        var file = input.getFile().get().getAsFile().toPath();
        var before = Files.readAttributes(file, BasicFileAttributes.class);
        var digest = HostManifest.sha256();
        long length;
        try (var stream = new DigestInputStream(Files.newInputStream(file), digest)) {
            length = stream.transferTo(OutputStream.nullOutputStream());
        }
        var after = Files.readAttributes(file, BasicFileAttributes.class);
        if (!before.isRegularFile() || before.size() != length || after.size() != length
                || !before.lastModifiedTime().equals(after.lastModifiedTime()) || !Objects.equals(before.fileKey(), after.fileKey())) {
            throw new IOException("Provenance input changed while reading: " + input.getLogicalName().get());
        }
        return new HostManifest.Input(input.getKind().get(), input.getLogicalName().get(), length,
            HexFormat.of().formatHex(digest.digest()));
    }
}
