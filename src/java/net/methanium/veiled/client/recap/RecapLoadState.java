package net.methanium.veiled.client.recap;

public enum RecapLoadState {
    PREPARING, REQUESTING, RECEIVING, DECODING, READY, RETRY_WAIT, FAILED_RETRYABLE, FAILED_FINAL;
    public boolean failed() { return this == FAILED_RETRYABLE || this == FAILED_FINAL; }
}
