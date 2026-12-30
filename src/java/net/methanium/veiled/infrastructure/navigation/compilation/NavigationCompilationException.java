package net.methanium.veiled.infrastructure.navigation.compilation;

/** Only graph-specific compilation/validation failures may be optional during publication. */
public final class NavigationCompilationException extends IllegalArgumentException {
    public NavigationCompilationException(String message) { super(message); }
    public NavigationCompilationException(String message, Throwable cause) { super(message, cause); }
}
