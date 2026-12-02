package net.methanium.veiled.infrastructure.voice;

import java.util.UUID;

public final class RadioVoiceMetadata {
    private static final long SIGNATURE_HIGH = 0x513CE0A2AEE4494BL;
    private static final long SIGNATURE_LOW = 0xD5028675DC38E100L;
    private static final long CLARITY_MASK = 0x7FL;

    private RadioVoiceMetadata() {}

    // Static SVC packets carry an anonymous sender separately from the decoder's stable stream ID.
    static UUID sender(UUID stream, int clarity) {
        return new UUID(stream.getMostSignificantBits() ^ SIGNATURE_HIGH,
            stream.getLeastSignificantBits() ^ (SIGNATURE_LOW | clarity));
    }

    public static int clarity(UUID stream, UUID sender) {
        long marker = stream.getLeastSignificantBits() ^ sender.getLeastSignificantBits();
        if ((stream.getMostSignificantBits() ^ sender.getMostSignificantBits()) != SIGNATURE_HIGH
                || (marker & ~CLARITY_MASK) != SIGNATURE_LOW) return 0;
        int clarity = (int) (marker & CLARITY_MASK);
        return clarity <= 100 ? clarity : 0;
    }
}
