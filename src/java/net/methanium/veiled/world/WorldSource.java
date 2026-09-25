package net.methanium.veiled.world;

public sealed interface WorldSource {
    record Template(String templateId, long revision) implements WorldSource {}
    record ExistingLevel(String levelId) implements WorldSource {}
}
