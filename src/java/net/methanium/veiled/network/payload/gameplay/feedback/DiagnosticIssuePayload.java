package net.methanium.veiled.network.payload.gameplay.feedback;

import java.util.List;
import net.methanium.veiled.map.validation.IssueLocation;

public record DiagnosticIssuePayload(String translationKey, List<String> arguments, String path, IssueLocation location) {
    public DiagnosticIssuePayload { arguments = List.copyOf(arguments); }
}
