package net.methanium.veiled.server.diagnostic;

import java.util.List;

public record OperationContext(String translationKey, List<String> arguments) {
    public OperationContext { arguments = List.copyOf(arguments); }
}
