package net.methanium.veiled.server;

import java.util.List;

public class VeiledOperationException extends RuntimeException {
    private final List<String> errors;

    public VeiledOperationException(String error) {
        this(List.of(error));
    }

    public VeiledOperationException(List<String> errors) {
        super(String.join("\n", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
