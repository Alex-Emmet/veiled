package net.methanium.veiled.network.view;

import java.util.List;

public record RoleSetupIssueView(RoleSetupIssueSeverity severity, String code, List<String> arguments) {
    public RoleSetupIssueView { arguments = List.copyOf(arguments); }
}
