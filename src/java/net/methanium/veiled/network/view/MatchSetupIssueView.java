package net.methanium.veiled.network.view;

import java.util.List;
import net.methanium.veiled.map.validation.IssueSeverity;

public record MatchSetupIssueView(IssueSeverity severity, String code, String path,
        SetupIssueDestination destination, List<String> arguments) {
    public MatchSetupIssueView { arguments = List.copyOf(arguments); }
}
