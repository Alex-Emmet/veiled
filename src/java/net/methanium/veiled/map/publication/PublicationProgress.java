package net.methanium.veiled.map.publication;

import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;

@FunctionalInterface
public interface PublicationProgress {
    PublicationProgress NONE = phase -> {};
    void entered(EditorSaveProgress.Phase phase);
}
