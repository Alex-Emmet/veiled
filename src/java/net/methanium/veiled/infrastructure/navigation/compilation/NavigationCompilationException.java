package net.methanium.veiled.infrastructure.navigation.compilation;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


/** Only graph-specific compilation/validation failures may be optional during publication. */
public final class NavigationCompilationException extends IllegalArgumentException {
    public NavigationCompilationException(String message) { super(message); }
    public NavigationCompilationException(String message, Throwable cause) { super(message, cause); }
}
