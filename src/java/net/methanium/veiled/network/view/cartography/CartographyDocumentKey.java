package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

public record CartographyDocumentKey(String sourceId, String mapId, String releaseIdentity, String sha256) {
    public CartographyDocumentKey {
        for (var id : new String[] {sourceId, mapId, releaseIdentity})
            if (id == null || id.isBlank() || id.length() > 256) throw new IllegalArgumentException("Invalid cartography identity");
        PackagePaths.requireHash(sha256);
    }
}
