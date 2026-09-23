package net.methanium.veiled.map.validation;

public record ValidationIssue(IssueSeverity severity, String code, String path, String message) {}
