package net.methanium.veiled.provenance;

import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;

public abstract class ManifestFileInput {
    @Input public abstract Property<String> getKind();
    @Input public abstract Property<String> getLogicalName();
    @InputFile @PathSensitive(PathSensitivity.NONE) public abstract RegularFileProperty getFile();
}
