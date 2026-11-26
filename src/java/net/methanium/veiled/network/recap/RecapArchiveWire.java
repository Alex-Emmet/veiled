package net.methanium.veiled.network.recap;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class RecapArchiveWire {
    static final int PAGE_BYTES = 24 * 1024;
    private static final int IDENTITY_CHARS = 512;
    private static final int CURSOR_CHARS = 54;

    public record Attempt(RecapKey key, long revision, UUID request, UUID token) {
        public Attempt {
            Objects.requireNonNull(key);
            Objects.requireNonNull(request);
            Objects.requireNonNull(token);
            RecapProtocol.revision(revision);
        }

        void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(key.roomEpoch());
            buf.writeUUID(key.matchId());
            buf.writeVarLong(revision);
            buf.writeUUID(request);
            buf.writeUUID(token);
        }

        static Attempt read(RegistryFriendlyByteBuf buf) {
            return new Attempt(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarLong(), buf.readUUID(), buf.readUUID());
        }
    }

    public record Address(Attempt attempt, RecapArchiveSection section, String identity, String cursor) {
        public Address {
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(section);
            if (identity == null || identity.length() > IDENTITY_CHARS || !identity.isEmpty() && !section.direct()) {
                throw new IllegalArgumentException("Invalid recap query identity");
            }
            validateCursor(cursor);
        }

        void write(RegistryFriendlyByteBuf buf) {
            attempt.write(buf);
            buf.writeVarInt(section.tag());
            buf.writeUtf(identity, IDENTITY_CHARS);
            writeCursor(buf, cursor);
        }

        static Address read(RegistryFriendlyByteBuf buf) {
            return new Address(Attempt.read(buf), readSection(buf), buf.readUtf(IDENTITY_CHARS), readCursor(buf));
        }
    }

    private RecapArchiveWire() {}

    static RecapArchiveSection readSection(RegistryFriendlyByteBuf buf) {
        int tag = buf.readVarInt();
        for (var value : RecapArchiveSection.values()) {
            if (value.tag() == tag) return value;
        }
        throw new IllegalArgumentException("Unknown recap archive section tag");
    }

    static void writeCursor(RegistryFriendlyByteBuf buf, String cursor) {
        buf.writeUtf(cursor, CURSOR_CHARS);
    }

    static String readCursor(RegistryFriendlyByteBuf buf) {
        return buf.readUtf(CURSOR_CHARS);
    }

    static void validateCursor(String cursor) {
        if (cursor == null || !cursor.isEmpty() && !cursor.matches("[A-Za-z0-9_-]{" + CURSOR_CHARS + "}")) {
            throw new IllegalArgumentException("Invalid recap page cursor");
        }
    }
}
