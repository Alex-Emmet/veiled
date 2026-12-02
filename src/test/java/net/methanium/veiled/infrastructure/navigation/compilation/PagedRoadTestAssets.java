package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.List;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.PathGraphAccess;

abstract class PagedRoadTestAssets implements PathGraphAccess {
    @Override public boolean pagedRoads() { return true; }
    @Override public Asset<PathCatalogue> catalogue() { throw new AssertionError("Unexpected aggregate decode"); }
    @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) { throw new AssertionError("Unexpected historical chunk"); }
}
