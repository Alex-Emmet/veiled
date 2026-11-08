package net.methanium.veiled.network.view;

import java.util.List;
import java.util.Objects;

public record PublicReferenceContent(BookReferenceView book, PublicMatchSettingsView settings, List<String> issueKeys) {
    public PublicReferenceContent {
        Objects.requireNonNull(book);
        issueKeys = List.copyOf(issueKeys);
    }
}
