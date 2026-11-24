package net.methanium.veiled.server.recap;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.methanium.veiled.network.recap.RecapArchiveSection;

final class RecapPageCursor {
    private final SecretKeySpec key;

    RecapPageCursor() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        key = new SecretKeySpec(bytes, "HmacSHA256");
    }

    String encode(UUID token, UUID viewer, RecapArchiveSection section, long ordinal) {
        var payload = ByteBuffer.allocate(40).putLong(ordinal).put(sign(token, viewer, section, ordinal));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.array());
    }

    long decode(UUID token, UUID viewer, RecapArchiveSection section, String cursor) {
        if (cursor.isEmpty()) return 0;
        byte[] encoded = Base64.getUrlDecoder().decode(cursor);
        if (encoded.length != 40) return -1;

        long ordinal = ByteBuffer.wrap(encoded).getLong();
        byte[] mac = Arrays.copyOfRange(encoded, Long.BYTES, encoded.length);
        return ordinal > 0 && MessageDigest.isEqual(sign(token, viewer, section, ordinal), mac) ? ordinal : -1;
    }

    private byte[] sign(UUID token, UUID viewer, RecapArchiveSection section, long ordinal) {
        var data = ByteBuffer.allocate(44).putLong(token.getMostSignificantBits()).putLong(token.getLeastSignificantBits())
            .putLong(viewer.getMostSignificantBits()).putLong(viewer.getLeastSignificantBits()).putInt(section.tag()).putLong(ordinal);
        try {
            Mac mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            return mac.doFinal(data.array());
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("Cannot authenticate recap cursor", impossible);
        }
    }
}
