package net.methanium.veiled.client.editor;

import java.util.Locale;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.network.view.cartography.PathSourceRef;
import net.minecraft.network.chat.Component;

public final class EditorSavePresentation {
    private EditorSavePresentation() {}

    public static Component sourceRevisions(PathSourceRef source) {
        if (!source.windowed()) return null;
        if (source.publishedRevision() < 0)
            return Component.translatable("hud.veiled.map_editor.unpublished_source_revision", source.repositoryRevision());
        return Component.translatable("hud.veiled.map_editor.source_revisions", source.repositoryRevision(), source.publishedRevision());
    }

    public static Component text(EditorSaveProgress progress) {
        if (progress == null) return null;
        String kind = progress.origin() == EditorSaveProgress.Origin.AUTOMATIC_CHECKPOINT ? "automatic"
            : progress.purpose() == EditorSaveProgress.Purpose.DRAFT ? "draft" : "publish";
        if (progress.outcome() == EditorSaveProgress.Outcome.RUNNING) {
            var compilation = progress.compilation();
            var phase = compilation == null
                ? Component.translatable("screen.veiled.map_editor.phase." + progress.phase().name().toLowerCase(Locale.ROOT))
                : Component.translatable("screen.veiled.map_editor.phase.compiling_progress", compilation.completed(), compilation.total());
            return Component.translatable("screen.veiled.map_editor.progress." + kind)
                .append(": ").append(phase);
        }
        String key = progress.outcome() == EditorSaveProgress.Outcome.SUCCEEDED ? kind + "_saved"
            : progress.outcome() == EditorSaveProgress.Outcome.FAILED
                && progress.finalization() == EditorSaveProgress.Finalization.RECOVERY_REQUIRED ? "reconciliation_required"
            : progress.outcome().name().toLowerCase(Locale.ROOT);
        var result = Component.translatable("screen.veiled.map_editor.progress." + key);
        return progress.committedRevision() == null ? result
            : result.append(Component.translatable("screen.veiled.map_editor.progress.revision", progress.committedRevision()));
    }
}
