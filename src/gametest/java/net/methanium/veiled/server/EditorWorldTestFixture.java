package net.methanium.veiled.server;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.runtime.RuntimeMap;

final class EditorWorldTestFixture {
    private EditorWorldTestFixture() {}

    static CompletableFuture<RuntimeMap> prepare(GameManager manager, String id, UUID owner, int radius) {
        return manager.worldHost.createNewEditorWorldAsync(id, owner, radius)
            .thenCompose(editor -> manager.worldHost.prepareEditorWorld(editor).thenApply(ignored -> editor));
    }
}
