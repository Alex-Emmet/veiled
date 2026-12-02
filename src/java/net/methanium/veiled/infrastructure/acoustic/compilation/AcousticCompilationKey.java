package net.methanium.veiled.infrastructure.acoustic.compilation;

public record AcousticCompilationKey(String runtimeId, long definitionRevision, long worldRevision, Purpose purpose) {
    public enum Purpose { MATCH, EDITOR, PUBLICATION }
    public static AcousticCompilationKey publication(String runtimeId, long draftRevision, long worldRevision) {
        return new AcousticCompilationKey(runtimeId, draftRevision, worldRevision, Purpose.PUBLICATION);
    }

    public static AcousticCompilationKey match(String runtimeId, long revision) {
        return new AcousticCompilationKey(runtimeId, revision, 0, Purpose.MATCH);
    }

    public static AcousticCompilationKey editor(String runtimeId, long draftRevision, long worldRevision) {
        return new AcousticCompilationKey(runtimeId, draftRevision, worldRevision, Purpose.EDITOR);
    }
}
