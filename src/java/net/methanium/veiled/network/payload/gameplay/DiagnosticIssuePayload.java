package net.methanium.veiled.network.payload.gameplay;

import java.util.List;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.server.diagnostic.DiagnosticIssue;

public record DiagnosticIssuePayload(String translationKey, List<String> arguments, String path, IssueLocation location) {
    public DiagnosticIssuePayload { arguments = List.copyOf(arguments); }

    public static DiagnosticIssuePayload from(DiagnosticIssue issue) {
        return new DiagnosticIssuePayload(issue.translationKey(), issue.arguments(), issue.path(), issue.location());
    }
}
