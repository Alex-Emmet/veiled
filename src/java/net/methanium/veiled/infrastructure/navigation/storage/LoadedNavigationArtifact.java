package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


/** Validated file content. Neither callers nor packets can mutate the retained bytes. */
public record LoadedNavigationArtifact(NavigationGraph graph, byte[] encoded, String hash) {
    public LoadedNavigationArtifact { encoded = encoded.clone(); }
    @Override public byte[] encoded() { return encoded.clone(); }
}
