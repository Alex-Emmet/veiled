package net.methanium.veiled.hosting.catalogue;

import java.io.IOException;

public final class CatalogueException extends IOException {
    public enum Reason { UNAVAILABLE, DESCRIPTOR_MISMATCH }
    private final Reason reason;
    public CatalogueException(Reason reason,String message) { super(message);this.reason=reason; }
    public CatalogueException(Reason reason,String message,IOException cause) { super(message,cause);this.reason=reason; }
    public Reason reason(){return reason;}
}
