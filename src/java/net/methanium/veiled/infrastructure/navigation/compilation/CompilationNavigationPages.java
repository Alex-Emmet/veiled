package net.methanium.veiled.infrastructure.navigation.compilation;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Optional;
import net.methanium.veiled.infrastructure.navigation.page.NavigationNodeRef;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPage;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;

final class CompilationNavigationPages {
    private static final int PAGE_CACHE_SIZE = 48;
    private final PagedNavigationFile file;
    private final Runnable checkpoint;
    private final LinkedHashMap<NavigationPageId, Optional<NavigationPage>> pages = new LinkedHashMap<>(16, .75f, true);

    CompilationNavigationPages(PagedNavigationFile file, Runnable checkpoint) {
        this.file = file;
        this.checkpoint = checkpoint;
    }

    NavigationPage page(NavigationPageId id) throws IOException {
        var cached = pages.get(id);
        if (cached != null) return cached.orElse(null);
        var loaded = file.page(id, checkpoint);
        if (pages.size() == PAGE_CACHE_SIZE) pages.pollFirstEntry();
        pages.put(id, Optional.ofNullable(loaded));
        return loaded;
    }

    NavigationPage.Node node(NavigationNodeRef ref) throws IOException {
        var page = page(ref.page());
        if (page == null || page.nodes().size() <= ref.localId()) {
            throw new IOException("Staged navigation contains a missing node reference");
        }
        return page.nodes().get(ref.localId());
    }
}
