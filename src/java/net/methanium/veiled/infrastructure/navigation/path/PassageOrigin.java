package net.methanium.veiled.infrastructure.navigation.path;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.navigation.DestinationKey;

record PassageOrigin(long passage, UUID from, UUID link, UUID to, DestinationKey destination) {
    static final int BYTES = 1 + 6 * Long.BYTES;

    PassageOrigin {
        Objects.requireNonNull(from);
        if (passage < 0 || (destination == null ? link == null || to == null : link != null || to != null))
            throw new IllegalArgumentException("Invalid road passage origin");
    }

    PassageOrigin(RoadIndex.Descriptor descriptor) {
        this(descriptor.id(), descriptor.fromId(), descriptor.linkId(), descriptor.toId(), descriptor.destination());
    }

    static void write(ByteBuffer buffer, PassageOrigin origin) {
        int end = buffer.position() + BYTES;
        if (origin != null) {
            buffer.put((byte) (origin.destination == null ? 1 : 2));
            put(buffer, origin.from);
            if (origin.destination == null) {
                put(buffer, origin.link);
                put(buffer, origin.to);
            } else buffer.put(HexFormat.of().parseHex(origin.destination.digest()));
        } else buffer.put((byte) 0);
        buffer.position(end);
    }

    static PassageOrigin read(ByteBuffer buffer, long passage) {
        return switch (buffer.get()) {
            case 0 -> null;
            case 1 -> new PassageOrigin(passage, get(buffer), get(buffer), get(buffer), null);
            case 2 -> {
                var from = get(buffer);
                var digest = new byte[32];
                buffer.get(digest);
                yield new PassageOrigin(passage, from, null, null, new DestinationKey(HexFormat.of().formatHex(digest)));
            }
            default -> throw new IllegalArgumentException("Invalid stored road passage origin");
        };
    }

    private static void put(ByteBuffer buffer, UUID id) {
        buffer.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID get(ByteBuffer buffer) { return new UUID(buffer.getLong(), buffer.getLong()); }
}
