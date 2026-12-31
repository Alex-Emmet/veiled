package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;

/** What a server would answer for a small published map. */
public final class NavigationReadFixtures {
    private NavigationReadFixtures() {}

    public record Served(DirectionTable directions, byte[] table, List<byte[]> pieces) {
        public byte[] bytes(int piece) { return piece == NavigationPieceAddress.TABLE ? table : pieces.get(piece); }
    }

    public static Served serve(NavigationArtifactStore store, MapDefinition map) throws IOException {
        store.save(map.worldTemplateId(), map.artifactRevision(), NavigationFixtures.stage(store, map));
        try (var source = store.loadSource(map.worldTemplateId(), map.artifactRevision(), NavigationValidationInput.from(map), () -> {},
                null, closed -> {})) {
            var pieces = new ArrayList<byte[]>();
            var table = source.directions().table();
            for (int piece = 0; piece < table.pieces().size(); piece++) pieces.add(source.directions().read(piece));
            return new Served(table, table.encode(), pieces);
        }
    }
}
