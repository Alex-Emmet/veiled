package net.methanium.veiled.infrastructure.world.runtime;

import java.nio.file.Path;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

record RuntimeTemplateSource(Path dimensionData, String stemSourceId) {
    static RuntimeTemplateSource find(WorldTemplateStore store, String id, long revision) {
        if (!store.exists(id, revision)) return null;
        var descriptor = store.require(id, revision);
        return new RuntimeTemplateSource(descriptor.dimension(), descriptor.stemSourceId());
    }
}
