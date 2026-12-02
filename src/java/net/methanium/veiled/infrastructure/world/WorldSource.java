package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

public sealed interface WorldSource {
    static WorldSource runtimeTemplate(String templateId, long artifactRevision) {
        return new Template(templateId, artifactRevision, false, true);
    }
    record Template(String templateId, long revision, boolean allowLegacyEditor, boolean matchVariant, WorldTemplateStore store) implements WorldSource {
        public Template(String templateId, long revision, boolean allowLegacyEditor, boolean matchVariant) { this(templateId, revision, allowLegacyEditor, matchVariant, null); }
        public Template(String templateId, long revision, boolean allowLegacyEditor) { this(templateId, revision, allowLegacyEditor, false); }
        public Template(String templateId, long revision) { this(templateId, revision, false); }
    }
    record ExistingLevel(String levelId) implements WorldSource {}
    record Directory(java.nio.file.Path path, String stemSourceId) implements WorldSource {}
    record Generated(String stemSourceId) implements WorldSource {}
}
