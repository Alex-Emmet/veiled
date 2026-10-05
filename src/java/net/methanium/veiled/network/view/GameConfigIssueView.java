package net.methanium.veiled.network.view;

import java.util.List;

public record GameConfigIssueView(String code, String settingId, List<String> arguments) {
    public GameConfigIssueView { arguments = List.copyOf(arguments); }
}
