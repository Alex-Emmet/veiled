package net.methanium.veiled.game.economy;

public final class ShopPurchaseException extends RuntimeException {
    private final ShopFailureCode code;
    public ShopPurchaseException(ShopFailureCode code) { super(code.name()); this.code = code; }
    public ShopFailureCode code() { return code; }
}
