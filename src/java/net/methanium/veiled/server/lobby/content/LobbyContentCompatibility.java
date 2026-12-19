package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;

import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;

import java.util.ArrayList;
import java.util.List;

import static net.methanium.veiled.server.lobby.content.LobbyContentIssue.Kind.*;

public final class LobbyContentCompatibility {
    private LobbyContentCompatibility() {}

    public static List<LobbyContentIssue> compare(LobbyContentRequirements required, HostContentSnapshot host) {
        if (required == null) return List.of(new LobbyContentIssue(LEGACY_CONTENT_UNVERIFIED, "manifest"));
        if (host == null) return List.of(new LobbyContentIssue(HOST_SNAPSHOT_MISSING, "host"));

        var problems = new ArrayList<LobbyContentIssue>();
        for (var entry : required.registryEntries()) {
            var installed = host.definitions().get(new HostContentSnapshot.EntryKey(entry.registry(), entry.id()));
            if (installed == null) problems.add(new LobbyContentIssue(ENTRY_MISSING, entry.id()));
            else if (!entry.definitionDigest().equals(installed.digest())) problems.add(new LobbyContentIssue(ENTRY_CHANGED, entry.id()));
            else if (installed.provider() == null || !installed.provider().isEmpty() && required.providers().stream()
                    .noneMatch(provider -> provider.providerId().equals(installed.provider()))) {
                problems.add(new LobbyContentIssue(PROVIDER_CONTRACT, entry.id()));
            }
        }
        for (var provider : required.providers()) {
            if (!provider.behaviorContract().equals(host.providers().get(provider.providerId()))) {
                problems.add(new LobbyContentIssue(PROVIDER_CONTRACT, provider.providerId()));
            }
        }
        if (!required.acousticSemantics().equals(host.acousticSemantics())) {
            problems.add(new LobbyContentIssue(ACOUSTIC_SEMANTICS, required.acousticSemantics()));
        }
        if (!supportsNavigation(host.navigationSemantics(), required.navigationSemantics())) {
            problems.add(new LobbyContentIssue(NAVIGATION_SEMANTICS, required.navigationSemantics()));
        }
        return List.copyOf(problems);
    }

    private static boolean supportsNavigation(String host, String required) {
        if (host.equals(required)) return true;
        return switch (host) {
            case NavigationMetadata.INDEXED_CORRIDOR_ENVELOPE_SEMANTICS ->
                required.equals(NavigationMetadata.ALL_APPROACHES_SEMANTICS)
                    || supportsNavigation(NavigationMetadata.CORRIDOR_ENVELOPE_SEMANTICS, required);
            case NavigationMetadata.ALL_APPROACHES_SEMANTICS ->
                supportsNavigation(NavigationMetadata.STABLE_DESTINATION_SEMANTICS, required);
            case NavigationMetadata.CORRIDOR_ENVELOPE_SEMANTICS ->
                supportsNavigation(NavigationMetadata.STABLE_DESTINATION_SEMANTICS, required);
            case NavigationMetadata.STABLE_DESTINATION_SEMANTICS ->
                supportsNavigation(NavigationMetadata.SHARDED_ROUTED_SEMANTICS, required);
            case NavigationMetadata.SHARDED_ROUTED_SEMANTICS ->
                supportsNavigation(NavigationMetadata.ROUTED_OVERLAY_SEMANTICS, required);
            case NavigationMetadata.ROUTED_OVERLAY_SEMANTICS ->
                required.equals(NavigationMetadata.AUTHORED_PATH_SEMANTICS) || required.equals(NavigationArtifactCodec.SEMANTICS);
            case NavigationMetadata.AUTHORED_PATH_SEMANTICS -> required.equals(NavigationArtifactCodec.SEMANTICS);
            default -> false;
        };
    }
}
